package dk.dbc.promat.service.api;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dk.dbc.promat.service.connectors.CatalogingUpdateConnector;
import dk.dbc.promat.service.connectors.CatalogingUpdateConnectorException;
import dk.dbc.promat.service.dto.BuggiSelectionRequest;
import dk.dbc.promat.service.dto.MetakompasSelectionRequest;
import dk.dbc.promat.service.dto.ServiceErrorCode;
import dk.dbc.promat.service.persistence.CaseStatus;
import dk.dbc.promat.service.persistence.PromatCase;
import dk.dbc.promat.service.persistence.PromatTask;
import dk.dbc.promat.service.persistence.TaskFieldType;
import dk.dbc.promat.service.taskdata.BuggiSelectionEntry;
import dk.dbc.promat.service.taskdata.MetakompasTaskData;
import dk.dbc.promat.service.taxonomy.TaxonomyCache;
import dk.dbc.promat.service.taxonomy.dto.Subject;
import dk.dbc.promat.service.taxonomy.dto.Taxonomy;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import java.util.ArrayList;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class MetakompasAndBuggiTaskSelectionsTest {
    // Every scale (Fortælleteknik) set, plus a mood
    private static final List<BuggiSelectionRequest> COMPLETE_BUGGI_SELECTION = List.of(
            new BuggiSelectionRequest("let-svaer", 2),
            new BuggiSelectionRequest("tekst-tegninger", 3),
            new BuggiSelectionRequest("kort-lang", 4),
            new BuggiSelectionRequest("virkelighed-fantasi", 5),
            new BuggiSelectionRequest("spaendende", 2));
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    public void rejectsMetakompasSelectionWithInvalidPath() {
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithTaxonomy();

        ServiceErrorException exception = assertThrows(ServiceErrorException.class, () ->
                taskSelections.writeMetakompasSelection(new PromatTask(),
                        new MetakompasSelectionRequest()
                                .withSuggestions(List.of(new MetakompasTaskData.Suggestion(
                                        List.of("handling", "not a real category"), "new word")))));

        assertThat(exception.getHttpStatus(), is(400));
        assertThat(exception.getServiceErrorDto().getCode(), is(ServiceErrorCode.INVALID_REQUEST));
        assertThat(exception.getServiceErrorDto().getCause(), is("Invalid metakompas path"));
    }

    @Test
    public void resolvesSelectedIdsById() throws ServiceErrorException {
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithTaxonomy();

        MetakompasTaskData result = taskSelections.writeMetakompasSelection(new PromatTask(),
                new MetakompasSelectionRequest().withIds(List.of(42)));

        // Every field asserted with a value distinct from every other field's - path/note (both
        // List<String>) and title/ref (both String) are positional constructor args a swap
        // wouldn't fail to compile, so this is what actually catches that regression.
        MetakompasTaskData.Entry entry = result.getEntries().getFirst();
        assertThat(entry.id(), is(42));
        assertThat(entry.title(), is("krimi"));
        assertThat(entry.path(), contains("ramme", "genre"));
        assertThat(entry.note(), contains("En bemærkning om krimigenren"));
        assertThat(entry.oftenUsed(), is(true));
        assertThat(entry.ref(), is("665-g-042"));
    }

    @Test
    public void acceptsSuggestionsWhenPathExists() throws ServiceErrorException {
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithTaxonomy();

        MetakompasTaskData result = taskSelections.writeMetakompasSelection(new PromatTask(),
                new MetakompasSelectionRequest()
                        .withSuggestions(List.of(
                                new MetakompasTaskData.Suggestion(List.of("handling", "handler om"), "new word"),
                                new MetakompasTaskData.Suggestion(List.of("handling", "handler om"), "another word"))));

        assertThat(result.getSuggestions().getFirst().path(), contains("handling", "handler om"));
        assertThat(result.getSuggestions().getFirst().title(), is("new word"));
        assertThat(result.getSuggestions().get(1).path(), contains("handling", "handler om"));
        assertThat(result.getSuggestions().get(1).title(), is("another word"));
    }

    @Test
    public void storesMetakompasSelectionDataAsParseableJson() throws Exception {
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithTaxonomy();
        PromatTask task = new PromatTask();

        taskSelections.writeMetakompasSelection(task,
                new MetakompasSelectionRequest()
                        .withIds(List.of(42))
                        .withSuggestions(List.of(new MetakompasTaskData.Suggestion(List.of("handling", "handler om"), "new word"))));

        MetakompasTaskData data = OBJECT_MAPPER.readValue(task.getData(), MetakompasTaskData.class);

        assertThat(data.getEntries().getFirst().id(), is(42));
        assertThat(data.getEntries().getFirst().title(), is("krimi"));
        assertThat(data.getSuggestions().getFirst().path(), contains("handling", "handler om"));
        assertThat(data.getSuggestions().getFirst().title(), is("new word"));
    }

    @Test
    public void storesBuggiSelectionDataAsParseableJson() throws Exception {
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithTaxonomy();
        PromatTask task = new PromatTask();

        taskSelections.writeBuggiSelection(task, List.of(new BuggiSelectionRequest("spaendende", 2)));

        List<BuggiSelectionEntry> data = OBJECT_MAPPER.readValue(task.getData(), new TypeReference<>() {});

        assertThat(data.getFirst().key(), is("spaendende"));
        assertThat(data.getFirst().name(), is("spændende"));
        assertThat(data.getFirst().marcSubfieldCode(), is("n"));
        assertThat(data.getFirst().value(), is(2));
    }

    @Test
    public void registerReadingExperienceRejectsEmptySelection() {
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithEntityManager(new PromatTask()
                .withId(123)
                .withTaskFieldType(TaskFieldType.READING_EXPERIENCE_CHILD)
                .withData(""));

        ServiceErrorException exception = assertThrows(ServiceErrorException.class, () ->
                taskSelections.registerReadingExperience(123));

        assertThat(exception.getHttpStatus(), is(400));
        assertThat(exception.getServiceErrorDto().getCause(), is("Empty selection"));
    }

    @Test
    public void registerReadingExperienceRegistersNonEmptyBuggiSelectionAndApprovesTask() throws Exception {
        PromatTask task = new PromatTask()
                .withId(123)
                .withTaskFieldType(TaskFieldType.READING_EXPERIENCE_CHILD)
                .withTargetFausts(List.of("12345678"));
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithEntityManager(task);
        taskSelections.writeBuggiSelection(task, COMPLETE_BUGGI_SELECTION);

        PromatTask registered = taskSelections.registerReadingExperience(123);

        verify(taskSelections.catalogingUpdateConnector).updateRecord(eq(TaskFieldType.READING_EXPERIENCE_CHILD), eq("870970:12345678"), anyString());
        assertThat(task.getApproved(), is(notNullValue()));
        assertThat(registered, is(task));
    }

    @Test
    public void registerReadingExperienceRejectsSelectionWithoutMarcMappingBeforeCallingUpdateService() throws Exception {
        // E.g. a category added to the taxonomy after the selection was saved
        PromatTask task = new PromatTask()
                .withId(123)
                .withTaskFieldType(TaskFieldType.READING_EXPERIENCE_ADULT)
                .withTargetFausts(List.of("12345678", "87654321"))
                .withData(OBJECT_MAPPER.writeValueAsString(new MetakompasTaskData().withEntries(List.of(
                        new MetakompasTaskData.Entry(List.of("ramme", "genre"), 1, "krimi", null, null, null),
                        new MetakompasTaskData.Entry(List.of("ramme", "ny kategori"), 2, "noget nyt", null, null, null)))));
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithEntityManager(task);

        ServiceErrorException exception = assertThrows(ServiceErrorException.class, () ->
                taskSelections.registerReadingExperience(123));

        assertThat(exception.getHttpStatus(), is(400));
        assertThat(exception.getServiceErrorDto().getCause(), is("No MARC mapping"));
        assertThat(exception.getServiceErrorDto().getDetails(), containsString("ny kategori"));
        verifyNoInteractions(taskSelections.catalogingUpdateConnector);
        assertThat(task.getApproved(), is((Object) null));
    }

    @Test
    public void registerReadingExperienceAgainKeepsApprovalDate() throws Exception {
        // A correction: registered before, saved again and registered again
        LocalDate approvedEarlier = LocalDate.now().minusDays(7);
        PromatTask task = new PromatTask()
                .withId(123)
                .withTaskFieldType(TaskFieldType.READING_EXPERIENCE_CHILD)
                .withTargetFausts(List.of("12345678"))
                .withApproved(approvedEarlier);
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithEntityManager(task);
        taskSelections.writeBuggiSelection(task, COMPLETE_BUGGI_SELECTION);

        taskSelections.registerReadingExperience(123);

        assertThat(task.getApproved(), is(approvedEarlier));
    }

    @Test
    public void registerReadingExperienceRejectsTaskRegisteredInMetakompasset() {
        PromatTask task = new PromatTask()
                .withId(123)
                .withTaskFieldType(TaskFieldType.METAKOMPAS)
                .withTargetFausts(List.of("12345678"))
                .withData("true");
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithEntityManager(task);

        ServiceErrorException exception = assertThrows(ServiceErrorException.class, () ->
                taskSelections.registerReadingExperience(123));

        assertThat(exception.getHttpStatus(), is(400));
        verifyNoInteractions(taskSelections.catalogingUpdateConnector);
        assertThat(task.getApproved(), is((Object) null));
    }

    @Test
    public void registerReadingExperienceDoesNotApproveTaskWhenUpdateServiceFails() throws Exception {
        PromatTask task = new PromatTask()
                .withId(123)
                .withTaskFieldType(TaskFieldType.READING_EXPERIENCE_CHILD)
                .withTargetFausts(List.of("12345678"));
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithEntityManager(task);
        taskSelections.writeBuggiSelection(task, COMPLETE_BUGGI_SELECTION);
        doThrow(new CatalogingUpdateConnectorException("update-service is down"))
                .when(taskSelections.catalogingUpdateConnector).updateRecord(any(TaskFieldType.class), anyString(), anyString());

        ServiceErrorException exception = assertThrows(ServiceErrorException.class, () ->
                taskSelections.registerReadingExperience(123));

        assertThat(exception.getHttpStatus(), is(502));
        assertThat(task.getApproved(), is((Object) null));
    }

    @Test
    public void registerReadingExperienceRequiresEveryBuggiScale() throws Exception {
        PromatTask task = new PromatTask()
                .withId(123)
                .withTaskFieldType(TaskFieldType.READING_EXPERIENCE_CHILD)
                .withTargetFausts(List.of("12345678"));
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithEntityManager(task);
        // let/svær and virkelighed/fantasi set, tekst/tegninger saved as 0 (not filled in yet), kort/lang missing
        taskSelections.writeBuggiSelection(task, List.of(
                new BuggiSelectionRequest("let-svaer", 2),
                new BuggiSelectionRequest("tekst-tegninger", 0),
                new BuggiSelectionRequest("virkelighed-fantasi", 5)));

        ServiceErrorException exception = assertThrows(ServiceErrorException.class, () ->
                taskSelections.registerReadingExperience(123));

        assertThat(exception.getHttpStatus(), is(400));
        assertThat(exception.getServiceErrorDto().getCause(), is("Incomplete selection"));
        assertThat(exception.getServiceErrorDto().getDetails(), containsString("kort/lang, tekst/tegninger"));
        verifyNoInteractions(taskSelections.catalogingUpdateConnector);
    }

    @Test
    public void registeringTheLastReadingExperienceTaskApprovesTheCase() throws Exception {
        PromatTask task = new PromatTask().withId(123).withTaskFieldType(TaskFieldType.READING_EXPERIENCE_CHILD)
                .withTargetFausts(List.of("12345678"));
        PromatCase promatCase = new PromatCase().withStatus(CaseStatus.PENDING_READING_EXPERIENCE)
                .withTasks(new ArrayList<>(List.of(task, new PromatTask().withTaskFieldType(TaskFieldType.BRIEF).withApproved(LocalDate.now()))));
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithEntityManager(task, promatCase);
        taskSelections.writeBuggiSelection(task, COMPLETE_BUGGI_SELECTION);

        taskSelections.registerReadingExperience(123);

        assertThat(promatCase.getStatus(), is(CaseStatus.APPROVED));
    }

    @Test
    public void caseWaitsWhileOtherReadingExperienceTasksAreNotRegistered() throws Exception {
        PromatTask task = new PromatTask().withId(123).withTaskFieldType(TaskFieldType.READING_EXPERIENCE_CHILD)
                .withTargetFausts(List.of("12345678"));
        PromatCase promatCase = new PromatCase().withStatus(CaseStatus.PENDING_READING_EXPERIENCE)
                .withTasks(new ArrayList<>(List.of(task, new PromatTask().withTaskFieldType(TaskFieldType.READING_EXPERIENCE_ADULT))));
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithEntityManager(task, promatCase);
        taskSelections.writeBuggiSelection(task, COMPLETE_BUGGI_SELECTION);

        taskSelections.registerReadingExperience(123);

        assertThat(promatCase.getStatus(), is(CaseStatus.PENDING_READING_EXPERIENCE));
    }

    @Test
    public void registeringATaskBeforeTheCaseIsApprovedLeavesTheCaseStatus() throws Exception {
        PromatTask task = new PromatTask().withId(123).withTaskFieldType(TaskFieldType.READING_EXPERIENCE_CHILD)
                .withTargetFausts(List.of("12345678"));
        PromatCase promatCase = new PromatCase().withStatus(CaseStatus.ASSIGNED).withTasks(new ArrayList<>(List.of(task)));
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithEntityManager(task, promatCase);
        taskSelections.writeBuggiSelection(task, COMPLETE_BUGGI_SELECTION);

        taskSelections.registerReadingExperience(123);

        assertThat(task.getApproved(), is(notNullValue()));
        assertThat(promatCase.getStatus(), is(CaseStatus.ASSIGNED));
    }

    @Test
    public void readingExperienceCantBeChangedOnClosedCase() {
        PromatTask task = new PromatTask().withId(123).withTaskFieldType(TaskFieldType.READING_EXPERIENCE_CHILD)
                .withTargetFausts(List.of("12345678"));
        PromatCase promatCase = new PromatCase().withStatus(CaseStatus.CLOSED).withTasks(new ArrayList<>(List.of(task)));
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithEntityManager(task, promatCase);

        ServiceErrorException onSave = assertThrows(ServiceErrorException.class, () ->
                taskSelections.resolveTaskForSelection(123, TaskFieldType.READING_EXPERIENCE_CHILD));
        ServiceErrorException onApprove = assertThrows(ServiceErrorException.class, () ->
                taskSelections.registerReadingExperience(123));

        assertThat(onSave.getHttpStatus(), is(409));
        assertThat(onApprove.getHttpStatus(), is(409));
        verifyNoInteractions(taskSelections.catalogingUpdateConnector);
    }

    @Test
    public void readingExperienceCanBeCorrectedOnExportedCase() throws Exception {
        // Registered on the record directly - the exported review isn't affected
        PromatTask task = new PromatTask().withId(123).withTaskFieldType(TaskFieldType.READING_EXPERIENCE_CHILD)
                .withTargetFausts(List.of("12345678")).withApproved(LocalDate.now().minusDays(30));
        PromatCase promatCase = new PromatCase().withStatus(CaseStatus.EXPORTED).withTasks(new ArrayList<>(List.of(task)));
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithEntityManager(task, promatCase);

        taskSelections.writeBuggiSelection(taskSelections.resolveTaskForSelection(123, TaskFieldType.READING_EXPERIENCE_CHILD),
                COMPLETE_BUGGI_SELECTION);
        taskSelections.registerReadingExperience(123);

        verify(taskSelections.catalogingUpdateConnector).updateRecord(eq(TaskFieldType.READING_EXPERIENCE_CHILD), eq("870970:12345678"), anyString());
        assertThat(promatCase.getStatus(), is(CaseStatus.EXPORTED));
    }

    @Test
    public void removesDuplicateBuggiOptionsKeepingTheLastValue() throws Exception {
        List<BuggiSelectionEntry> saved = taskSelectionsWithTaxonomy().writeBuggiSelection(new PromatTask(), List.of(
                new BuggiSelectionRequest("spaendende", 2),
                new BuggiSelectionRequest("let-svaer", 3),
                new BuggiSelectionRequest("spaendende", 4)));

        assertThat(saved.stream().map(BuggiSelectionEntry::key).toList(), contains("spaendende", "let-svaer"));
        assertThat(saved.getFirst().value(), is(4));
    }

    @Test
    public void removesDuplicateMetakompasSubjectsAndSuggestions() throws Exception {
        MetakompasTaskData saved = taskSelectionsWithTaxonomy().writeMetakompasSelection(new PromatTask(),
                new MetakompasSelectionRequest()
                        .withIds(List.of(42, 42))
                        .withSuggestions(List.of(
                                new MetakompasTaskData.Suggestion(List.of("handling", "handler om"), "new word"),
                                new MetakompasTaskData.Suggestion(List.of("handling", "handler om"), "new word"))));

        assertThat(saved.getEntries().size(), is(1));
        assertThat(saved.getSuggestions().size(), is(1));
    }

    @Test
    public void dropsSuggestionRepeatingASelectedSubjectInTheSameCategory() throws Exception {
        // Subject 42 is "krimi" under ramme -> genre
        MetakompasTaskData saved = taskSelectionsWithTaxonomy().writeMetakompasSelection(new PromatTask(),
                new MetakompasSelectionRequest()
                        .withIds(List.of(42))
                        .withSuggestions(List.of(
                                new MetakompasTaskData.Suggestion(List.of("ramme", "genre"), "krimi"),
                                // Different capitalisation may be a different word (proper noun), so it's kept
                                new MetakompasTaskData.Suggestion(List.of("ramme", "genre"), "Krimi"),
                                // Same word, other category - kept
                                new MetakompasTaskData.Suggestion(List.of("handling", "handler om"), "krimi"))));

        assertThat(saved.getEntries().size(), is(1));
        assertThat(saved.getSuggestions().stream().map(MetakompasTaskData.Suggestion::title).toList(), contains("Krimi", "krimi"));
        assertThat(saved.getSuggestions().get(1).path(), contains("handling", "handler om"));
    }

    @Test
    public void resolvesTaskOfTheExpectedType() throws ServiceErrorException {
        PromatTask task = new PromatTask().withId(123).withTaskFieldType(TaskFieldType.READING_EXPERIENCE_ADULT);

        assertThat(taskSelectionsWithTask(task).resolveTaskForSelection(123, TaskFieldType.READING_EXPERIENCE_ADULT), is(task));
    }

    @Test
    public void rejectsSelectionOnTaskRegisteredInMetakompasset() {
        MetakompasAndBuggiTaskSelections taskSelections = taskSelectionsWithTask(
                new PromatTask().withId(123).withTaskFieldType(TaskFieldType.METAKOMPAS));

        ServiceErrorException exception = assertThrows(ServiceErrorException.class, () ->
                taskSelections.resolveTaskForSelection(123, TaskFieldType.READING_EXPERIENCE_ADULT));

        assertThat(exception.getHttpStatus(), is(400));
        assertThat(exception.getServiceErrorDto().getCause(), is("Wrong task type"));
    }

    @Test
    public void directDataWriteIsOnlyRejectedForTasksRegisteredInPromat() {
        MetakompasAndBuggiTaskSelections taskSelections = new MetakompasAndBuggiTaskSelections();

        assertThat(taskSelections.isDirectDataWriteAllowed(TaskFieldType.READING_EXPERIENCE_ADULT, "{}"), is(false));
        assertThat(taskSelections.isDirectDataWriteAllowed(TaskFieldType.READING_EXPERIENCE_CHILD, "[]"), is(false));
        assertThat(taskSelections.isDirectDataWriteAllowed(TaskFieldType.READING_EXPERIENCE_ADULT, ""), is(true));
        assertThat(taskSelections.isDirectDataWriteAllowed(TaskFieldType.METAKOMPAS, "true"), is(true));
        assertThat(taskSelections.isDirectDataWriteAllowed(TaskFieldType.BRIEF, "text"), is(true));
    }

    private MetakompasAndBuggiTaskSelections taskSelectionsWithTask(PromatTask task) {
        return taskSelectionsWithEntityManager(task);
    }

    private MetakompasAndBuggiTaskSelections taskSelectionsWithTaxonomy() {
        Taxonomy taxonomy = new Taxonomy();
        taxonomy.put(new Subject()
                .withId(42)
                .withTitle("krimi")
                .withPath(List.of("ramme", "genre"))
                .withNote("En bemærkning om krimigenren")
                .withOftenUsed(true)
                .withRef("665-g-042"), "ramme", "genre");

        TaxonomyCache taxonomyCache = new TaxonomyCache();
        taxonomyCache.set(taxonomy);

        MetakompasAndBuggiTaskSelections taskSelections = new MetakompasAndBuggiTaskSelections();
        taskSelections.taxonomyCache = taxonomyCache;
        return taskSelections;
    }

    private MetakompasAndBuggiTaskSelections taskSelectionsWithEntityManager(PromatTask task) {
        return taskSelectionsWithEntityManager(task, new PromatCase());
    }

    @SuppressWarnings("unchecked")
    private MetakompasAndBuggiTaskSelections taskSelectionsWithEntityManager(PromatTask task, PromatCase promatCase) {
        TypedQuery<PromatCase> query = mock(TypedQuery.class);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getSingleResult()).thenReturn(promatCase);

        EntityManager entityManager = mock(EntityManager.class);
        when(entityManager.find(PromatTask.class, 123)).thenReturn(task);
        when(entityManager.createNamedQuery(PromatCase.GET_CASE_WITH_TASK_ID_NAME, PromatCase.class)).thenReturn(query);

        MetakompasAndBuggiTaskSelections taskSelections = new MetakompasAndBuggiTaskSelections();
        taskSelections.entityManager = entityManager;
        taskSelections.catalogingUpdateConnector = mock(CatalogingUpdateConnector.class);
        return taskSelections;
    }
}
