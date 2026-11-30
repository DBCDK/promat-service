package dk.dbc.promat.service.api;

import dk.dbc.promat.service.dto.BuggiOption;
import dk.dbc.promat.service.dto.BuggiOptionGroup;
import dk.dbc.promat.service.dto.BuggiSelectionRequest;
import dk.dbc.promat.service.taskdata.BuggiSelectionEntry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BuggiVocabularyTest {

    @Test
    void groupsHaveTheValueRangesUsedInMetakompasset() {
        Map<String, BuggiOptionGroup> groups = BuggiVocabulary.groups().stream()
                .collect(Collectors.toMap(BuggiOptionGroup::name, group -> group));

        assertThat(groups.keySet().size(), is(3));
        assertRange(groups.get("Fortælleteknik (læsbarhed)"), 1, 5);
        assertRange(groups.get("Stemning"), 0, 5);
        assertRange(groups.get("Tema"), 0, 5);
    }

    @Test
    void optionKeysAreUnchanged() {
        // The keys are part of the API contract used by PUT /tasks/{taskId}/reading-experience/child
        List<String> keys = BuggiVocabulary.groups().stream()
                .flatMap(group -> group.options().stream())
                .map(BuggiOption::key)
                .toList();

        assertThat(keys, contains("kort-lang", "let-svaer", "tekst-tegninger", "virkelighed-fantasi",
                "rar", "sjov", "romantisk", "spaendende", "trist", "uhyggelig", "tankevaekkende",
                "dyr", "sport", "venskaber", "mit-liv", "ud-i-fremtiden", "skaeve-karakterer", "den-store-verden",
                "fantasy", "gys", "eventyrlig", "action", "gaming"));
    }

    @Test
    void groupKeysAreUnchanged() {
        // The keys are part of the API contract of GET /buggi/options
        List<String> keys = BuggiVocabulary.groups().stream()
                .map(BuggiOptionGroup::key)
                .toList();

        assertThat(keys, contains("fortaelleteknik", "stemning", "tema"));
    }

    @Test
    void optionsHaveTheirMarcSubfieldCode() {
        // Fortælleteknik holds both s and u options, so the code belongs to the option, not the group
        Map<String, List<String>> codesByGroup = BuggiVocabulary.groups().stream()
                .collect(Collectors.toMap(BuggiOptionGroup::name, group -> group.options().stream()
                        .map(BuggiOption::marcSubfieldCode).toList()));

        assertThat(codesByGroup.get("Fortælleteknik (læsbarhed)"), contains("s", "s", "s", "u"));
        assertThat(codesByGroup.get("Stemning").stream().distinct().toList(), contains("n"));
        assertThat(codesByGroup.get("Tema").stream().distinct().toList(), contains("e"));
    }

    @Test
    void scaleMayBeSavedWithoutValue() throws ServiceErrorException {
        // let/svær, 0 = not filled in yet - allowed in a draft, must be set before registration
        BuggiSelectionEntry entry = BuggiVocabulary.resolve(new BuggiSelectionRequest("let-svaer", 0));

        assertThat(entry.value(), is(0));
    }

    @Test
    void negativeValueIsRejected() {
        assertThrows(ServiceErrorException.class, () -> BuggiVocabulary.resolve(new BuggiSelectionRequest("let-svaer", -1)));
    }

    @Test
    void scaleValueIsResolved() throws ServiceErrorException {
        BuggiSelectionEntry entry = BuggiVocabulary.resolve(new BuggiSelectionRequest("let-svaer", 1));

        assertThat(entry.key(), is("let-svaer"));
        assertThat(entry.name(), is("let/svær"));
        assertThat(entry.marcSubfieldCode(), is("s"));
        assertThat(entry.value(), is(1));
    }

    @Test
    void moodMayBeNotChosen() throws ServiceErrorException {
        // spændende, value 0 = not chosen
        BuggiSelectionEntry entry = BuggiVocabulary.resolve(new BuggiSelectionRequest("spaendende", 0));

        assertThat(entry.marcSubfieldCode(), is("n"));
        assertThat(entry.value(), is(0));
    }

    @Test
    void valueAboveRangeIsRejected() {
        assertThrows(ServiceErrorException.class, () -> BuggiVocabulary.resolve(new BuggiSelectionRequest("spaendende", 6)));
    }

    @Test
    void unknownOptionIsRejected() {
        assertThrows(ServiceErrorException.class, () -> BuggiVocabulary.resolve(new BuggiSelectionRequest("findes-ikke", 1)));
        assertThrows(ServiceErrorException.class, () -> BuggiVocabulary.resolve(new BuggiSelectionRequest(null, 1)));
    }

    private static void assertRange(BuggiOptionGroup group, int minValue, int maxValue) {
        assertThat(group.name() + " minValue", group.minValue(), is(minValue));
        assertThat(group.name() + " maxValue", group.maxValue(), is(maxValue));
    }
}
