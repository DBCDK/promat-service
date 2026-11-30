package dk.dbc.promat.service.api;

import dk.dbc.promat.service.ContainerTest;
import dk.dbc.promat.service.connector.PromatServiceConnectorException;
import dk.dbc.promat.service.connector.PromatServiceConnectorUnexpectedStatusCodeException;
import dk.dbc.promat.service.dto.BuggiSelectionRequest;
import dk.dbc.promat.service.dto.CaseRequest;
import dk.dbc.promat.service.dto.MetakompasSelectionRequest;
import dk.dbc.promat.service.dto.Tag;
import dk.dbc.promat.service.dto.TagList;
import dk.dbc.promat.service.dto.TaskDto;
import dk.dbc.promat.service.persistence.CaseStatus;
import dk.dbc.promat.service.persistence.MaterialType;
import dk.dbc.promat.service.persistence.PromatCase;
import dk.dbc.promat.service.persistence.PromatTask;
import dk.dbc.promat.service.persistence.TaskFieldType;
import dk.dbc.promat.service.persistence.TaskType;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static jakarta.ws.rs.core.Response.Status.BAD_REQUEST;
import static jakarta.ws.rs.core.Response.Status.CONFLICT;
import static jakarta.ws.rs.core.Response.Status.CREATED;
import static jakarta.ws.rs.core.Response.Status.NOT_FOUND;
import static jakarta.ws.rs.core.Response.Status.OK;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.notNullValue;
import static org.hamcrest.CoreMatchers.nullValue;
import static org.hamcrest.MatcherAssert.assertThat;

// Covers the PUT tasks/{taskId}/reading-experience/adult|child endpoints and the legacy POST cases/{pid}/buggi
// endpoint's selection sharing across target fausts. CasesIT covers the rest of the legacy endpoint.
public class CaseTaskSelectionIT extends ContainerTest {
    // Every Buggi scale set, plus a mood
    private static final List<BuggiSelectionRequest> COMPLETE_BUGGI_SELECTION = List.of(
            new BuggiSelectionRequest("let-svaer", 2),
            new BuggiSelectionRequest("tekst-tegninger", 3),
            new BuggiSelectionRequest("kort-lang", 4),
            new BuggiSelectionRequest("virkelighed-fantasi", 5),
            new BuggiSelectionRequest("spaendende", 2));

    @Test
    void testSelectionsAreSavedOnReadingExperienceTasks() throws PromatServiceConnectorException {
        String faust = "94001120";
        PromatCase aCase = postAndAssert("v1/api/cases",
                makeRequest(faust, TaskFieldType.READING_EXPERIENCE_ADULT, TaskFieldType.READING_EXPERIENCE_CHILD), PromatCase.class, CREATED);
        int metakompasTaskId = ContainerTest.findTaskByFieldType(aCase, TaskFieldType.READING_EXPERIENCE_ADULT).getId();
        int buggiTaskId = ContainerTest.findTaskByFieldType(aCase, TaskFieldType.READING_EXPERIENCE_CHILD).getId();

        // The IT container has no taxonomy, so the Metakompas selection is saved empty
        assertThat(promatServiceConnector.putMetakompasSelection(metakompasTaskId, new MetakompasSelectionRequest())
                .getEntries().size(), is(0));
        assertThat(promatServiceConnector.putBuggiSelection(buggiTaskId, List.of(new BuggiSelectionRequest("let-svaer", 1)))
                .getFirst().value(), is(1));

        deleteResponse("v1/api/cases/" + aCase.getId());
    }

    @Test
    void testSelectionsRejectedOnTasksRegisteredInMetakompasset() {
        String faust = "94001111";
        PromatCase aCase = postAndAssert("v1/api/cases",
                makeRequest(faust, TaskFieldType.METAKOMPAS, TaskFieldType.BUGGI), PromatCase.class, CREATED);
        int metakompasTaskId = ContainerTest.findTaskByFieldType(aCase, TaskFieldType.METAKOMPAS).getId();
        int buggiTaskId = ContainerTest.findTaskByFieldType(aCase, TaskFieldType.BUGGI).getId();

        assertPromatThrows(BAD_REQUEST, () -> promatServiceConnector.putMetakompasSelection(metakompasTaskId,
                new MetakompasSelectionRequest().withIds(List.of())));
        assertPromatThrows(BAD_REQUEST, () -> promatServiceConnector.putBuggiSelection(buggiTaskId,
                List.of(new BuggiSelectionRequest("let-svaer", 1))));

        deleteResponse("v1/api/cases/" + aCase.getId());
    }

    // Reading experience tasks aren't approved with the case: the editor's approval sends the case to
    // PENDING_READING_EXPERIENCE, and registering the last reading experience task approves it.
    @Test
    void testCaseWaitsForReadingExperienceTasks() throws Exception {
        stubUpdateServiceOk();
        String faust = "94001122";
        PromatCase aCase = postAndAssert("v1/api/cases",
                makeRequest(faust, TaskFieldType.BRIEF, TaskFieldType.READING_EXPERIENCE_CHILD).withReviewer(1),
                PromatCase.class, CREATED);
        int buggiTaskId = ContainerTest.findTaskByFieldType(aCase, TaskFieldType.READING_EXPERIENCE_CHILD).getId();
        promatServiceConnector.putBuggiSelection(buggiTaskId, COMPLETE_BUGGI_SELECTION);

        setStatus(aCase, CaseStatus.PENDING_APPROVAL, 200);
        PromatCase approved = setStatus(aCase, CaseStatus.APPROVED, 200);
        assertThat(approved.getStatus(), is(CaseStatus.PENDING_READING_EXPERIENCE));
        assertThat("brief approved", ContainerTest.findTaskByFieldType(approved, TaskFieldType.BRIEF).getApproved(), is(notNullValue()));
        assertThat("buggi not approved", ContainerTest.findTaskByFieldType(approved, TaskFieldType.READING_EXPERIENCE_CHILD).getApproved(), is(nullValue()));


        assertThat(postResponse("v1/api/tasks/" + buggiTaskId + "/reading-experience/register", null, PromatTask.class, OK).getApproved(), is(notNullValue()));
        PromatCase afterRegistration = promatServiceConnector.getCase(aCase.getId());
        assertThat(afterRegistration.getStatus(), is(CaseStatus.APPROVED));
        assertThat(ContainerTest.findTaskByFieldType(afterRegistration, TaskFieldType.READING_EXPERIENCE_CHILD).getApproved(), is(notNullValue()));

        // A reading experience task added to the approved case makes it wait again
        Response response = postResponse("v1/api/cases/" + aCase.getId() + "/tasks", new TaskDto()
                .withTaskFieldType(TaskFieldType.READING_EXPERIENCE_ADULT)
                .withTaskType(TaskType.GROUP_1_LESS_THAN_100_PAGES)
                .withTargetFausts(List.of(faust)));
        assertThat(response.getStatus(), is(CREATED.getStatusCode()));
        assertThat(promatServiceConnector.getCase(aCase.getId()).getStatus(), is(CaseStatus.PENDING_READING_EXPERIENCE));

        deleteResponse("v1/api/cases/" + aCase.getId());
    }

    // A case with both kinds waits for Metakompasset first. Approving it by hand from PENDING_EXTERNAL
    // approves the Metakompasset task, but not the reading experience task.
    @Test
    void testCaseWithOldAndNewTasksWaitsForBoth() throws Exception {
        String faust = "94001123";
        PromatCase aCase = postAndAssert("v1/api/cases",
                makeRequest(faust, TaskFieldType.METAKOMPAS, TaskFieldType.READING_EXPERIENCE_ADULT).withReviewer(1),
                PromatCase.class, CREATED);

        setStatus(aCase, CaseStatus.PENDING_APPROVAL, 200);
        assertThat(setStatus(aCase, CaseStatus.APPROVED, 200).getStatus(), is(CaseStatus.PENDING_EXTERNAL));

        PromatCase promoted = setStatus(aCase, CaseStatus.APPROVED, 200);
        assertThat(promoted.getStatus(), is(CaseStatus.PENDING_READING_EXPERIENCE));
        assertThat(ContainerTest.findTaskByFieldType(promoted, TaskFieldType.METAKOMPAS).getApproved(), is(notNullValue()));
        assertThat(ContainerTest.findTaskByFieldType(promoted, TaskFieldType.READING_EXPERIENCE_ADULT).getApproved(), is(nullValue()));

        deleteResponse("v1/api/cases/" + aCase.getId());
    }

    // As from PENDING_EXTERNAL, the editor can approve a case in PENDING_READING_EXPERIENCE by hand, e.g. when a
    // task can't be registered. Its reading experience tasks are then approved without being registered.
    @Test
    void testEditorCanApproveWithoutRegistration() throws Exception {
        String faust = "94001126";
        PromatCase aCase = postAndAssert("v1/api/cases",
                makeRequest(faust, TaskFieldType.BRIEF, TaskFieldType.READING_EXPERIENCE_CHILD).withReviewer(1),
                PromatCase.class, CREATED);

        setStatus(aCase, CaseStatus.PENDING_APPROVAL, 200);
        assertThat(setStatus(aCase, CaseStatus.APPROVED, 200).getStatus(), is(CaseStatus.PENDING_READING_EXPERIENCE));

        PromatCase promoted = setStatus(aCase, CaseStatus.APPROVED, 200);
        assertThat(promoted.getStatus(), is(CaseStatus.APPROVED));
        assertThat(ContainerTest.findTaskByFieldType(promoted, TaskFieldType.READING_EXPERIENCE_CHILD).getApproved(), is(notNullValue()));

        deleteResponse("v1/api/cases/" + aCase.getId());
    }

    @Test
    void testReadingExperienceCantBeChangedOnClosedCase() throws Exception {
        String faust = "94001124";
        PromatCase aCase = postAndAssert("v1/api/cases",
                makeRequest(faust, TaskFieldType.READING_EXPERIENCE_CHILD), PromatCase.class, CREATED);
        int buggiTaskId = ContainerTest.findTaskByFieldType(aCase, TaskFieldType.READING_EXPERIENCE_CHILD).getId();
        setStatus(aCase, CaseStatus.CLOSED, 200);

        assertPromatThrows(CONFLICT, () -> promatServiceConnector.putBuggiSelection(buggiTaskId, COMPLETE_BUGGI_SELECTION));
        postResponse("v1/api/tasks/" + buggiTaskId + "/reading-experience/register", null, String.class, CONFLICT);

        deleteResponse("v1/api/cases/" + aCase.getId());
    }

    @Test
    void testGetTask() throws Exception {
        String faust = "94001125";
        PromatCase aCase = postAndAssert("v1/api/cases",
                makeRequest(faust, TaskFieldType.READING_EXPERIENCE_CHILD), PromatCase.class, CREATED);
        int buggiTaskId = ContainerTest.findTaskByFieldType(aCase, TaskFieldType.READING_EXPERIENCE_CHILD).getId();
        promatServiceConnector.putBuggiSelection(buggiTaskId, List.of(new BuggiSelectionRequest("let-svaer", 1)));

        PromatTask task = promatServiceConnector.getTask(buggiTaskId);
        assertThat(task.getTaskFieldType(), is(TaskFieldType.READING_EXPERIENCE_CHILD));
        assertThat(task.getTargetFausts(), is(List.of(faust)));
        assertThat("selection included", task.getData().contains("\"let/svær\""), is(true));
        assertPromatThrows(NOT_FOUND, () -> promatServiceConnector.getTask(999999));

        deleteResponse("v1/api/cases/" + aCase.getId());
    }

    private PromatCase setStatus(PromatCase aCase, CaseStatus status, int expectedStatusCode) throws Exception {
        Response response = postResponse("v1/api/cases/" + aCase.getId(), new CaseRequest().withStatus(status));
        assertThat("status " + status, response.getStatus(), is(expectedStatusCode));
        return expectedStatusCode == 200 ? mapper.readValue(response.readEntity(String.class), PromatCase.class) : null;
    }

    private static void stubUpdateServiceOk() {
        wireMockServer.stubFor(post(urlEqualTo("/api/v1/updateservice"))
                .willReturn(okJson("{\"updateStatusEnumDTO\":\"OK\"}")));
    }

    // The legacy endpoint resolves its task by faust, but the write is task-scoped - approving
    // via either faust writes the one shared selection.
    @Test
    void testLegacyBuggiEndpointSharesSelectionAcrossTargetFausts() throws PromatServiceConnectorException, IOException {
        String descriptor = "870170-BASIS:";
        String firstFaust = "94001113";
        String secondFaust = "94001114";
        PromatCase aCase = postAndAssert("v1/api/cases",
                makeRequestWithTargetFausts(firstFaust, TaskFieldType.BUGGI, firstFaust, secondFaust),
                PromatCase.class, CREATED);
        int taskId = ContainerTest.findTaskByFieldType(aCase, TaskFieldType.BUGGI).getId();

        promatServiceConnector.approveBuggiTask(descriptor + firstFaust, new TagList(new Tag("legacy-first", 1)));
        promatServiceConnector.approveBuggiTask(descriptor + secondFaust, new TagList(new Tag("legacy-second", 2)));

        PromatCase fullCase = promatServiceConnector.getCase(aCase.getId());
        PromatTask task = ContainerTest.findTaskByFieldType(fullCase, TaskFieldType.BUGGI);
        assertThat(mapper.readValue(task.getData(), TagList.class).getTags().get(0).getName(), is("legacy-second"));

        deleteResponse("v1/api/cases/" + aCase.getId());
    }

    @Test
    void testBuggiSelectionValidation() throws PromatServiceConnectorException {
        String faust = "94001116";
        // A BKM task, not READING_EXPERIENCE_CHILD - the endpoint should reject writing to it
        PromatCase aCase = postAndAssert("v1/api/cases", makeRequest(faust, TaskFieldType.BKM), PromatCase.class, CREATED);
        int taskId = ContainerTest.findTaskByFieldType(aCase, TaskFieldType.BKM).getId();

        assertPromatThrows(BAD_REQUEST, () -> promatServiceConnector.putBuggiSelection(taskId, List.of(new BuggiSelectionRequest("let-svaer", 1))));
        assertPromatThrows(NOT_FOUND, () -> promatServiceConnector.putBuggiSelection(999999, List.of(new BuggiSelectionRequest("let-svaer", 1))));

        deleteResponse("v1/api/cases/" + aCase.getId());
    }

    private CaseRequest makeRequest(String faust, TaskFieldType... tasks) {
        return new CaseRequest()
                .withTitle("Title for " + faust)
                .withDetails("Details for " + faust)
                .withPrimaryFaust(faust)
                .withEditor(10)
                .withSubjects(Arrays.asList(3, 4))
                .withDeadline(LocalDate.now().plus(10, ChronoUnit.DAYS).toString())
                .withMaterialType(MaterialType.BOOK)
                .withTasks(Arrays.stream(tasks)
                        .map(tf -> new TaskDto().withTaskFieldType(tf).withTaskType(TaskType.GROUP_1_LESS_THAN_100_PAGES).withTargetFausts(List.of(faust)))
                        .toList());
    }

    // A single task targeting more than one faust, for the shared-selection tests.
    private CaseRequest makeRequestWithTargetFausts(String primaryFaust, TaskFieldType taskFieldType, String... targetFausts) {
        return makeRequest(primaryFaust)
                .withTasks(List.of(new TaskDto()
                        .withTaskType(TaskType.GROUP_1_LESS_THAN_100_PAGES)
                        .withTaskFieldType(taskFieldType)
                        .withTargetFausts(List.of(targetFausts))));
    }

    private void assertPromatThrows(Response.Status status, Callable<?> callable) {
        try {
            callable.call();
            Assertions.fail("Expected call to throw, but it returned normally");
        } catch (PromatServiceConnectorUnexpectedStatusCodeException pe) {
            Assertions.assertEquals(status.getStatusCode(), pe.getStatusCode(),
                    "Client was expected to throw an exception containing status code " + status);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
