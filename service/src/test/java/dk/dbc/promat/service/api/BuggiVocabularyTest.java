package dk.dbc.promat.service.api;

import dk.dbc.promat.service.dto.BuggiOption;
import dk.dbc.promat.service.dto.BuggiSelectionRequest;
import dk.dbc.promat.service.taskdata.BuggiSelectionEntry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BuggiVocabularyTest {

    @Test
    void optionsHaveTheValueRangesUsedInMetakompasset() {
        Map<String, BuggiOption> options = BuggiVocabulary.options().stream()
                .collect(Collectors.toMap(BuggiOption::key, Function.identity()));

        // Fortælleteknik (scales)
        assertRange(options.get("kort-lang"), 1, 5);
        assertRange(options.get("virkelig-fantasi"), 1, 5);
        // Stemning
        assertRange(options.get("spaendende"), 0, 5);
        // Tema
        assertRange(options.get("gaming"), 0, 5);
    }

    @Test
    void optionKeysAreUnchanged() {
        // The keys are part of the API contract used by PUT /tasks/{taskId}/reading-experience/child
        List<String> keys = BuggiVocabulary.options().stream()
                .map(BuggiOption::key)
                .toList();

        assertThat(keys, contains("kort-lang", "let-svaer", "tekst-tegninger", "virkelig-fantasi",
                "rar", "sjov", "romantisk", "spaendende", "trist", "uhyggelig", "tankevaekkende",
                "dyr", "sport", "venskaber", "mit-liv", "ud-i-fremtiden", "skaeve-karakterer", "den-store-verden",
                "fantasy", "gys", "eventyrlig", "action", "gaming"));
    }

    @Test
    void optionKeysAreDerivedFromTheirNames() {
        for(BuggiOption option : BuggiVocabulary.options()) {
            assertThat(option.name(), option.key(), is(slug(option.name())));
        }
    }

    @Test
    void optionsHaveTheirMarcSubfieldCode() {
        List<String> codes = BuggiVocabulary.options().stream()
                .map(BuggiOption::marcSubfieldCode)
                .toList();

        assertThat(codes, contains("s", "s", "s", "u",
                "n", "n", "n", "n", "n", "n", "n",
                "e", "e", "e", "e", "e", "e", "e", "e", "e", "e", "e", "e"));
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

    private static String slug(String name) {
        return name.toLowerCase(Locale.ROOT)
                .replace("æ", "ae")
                .replace("ø", "oe")
                .replace("å", "aa")
                .replace(' ', '-')
                .replace('/', '-');
    }

    private static void assertRange(BuggiOption option, int minValue, int maxValue) {
        assertThat(option.key() + " minValue", option.minValue(), is(minValue));
        assertThat(option.key() + " maxValue", option.maxValue(), is(maxValue));
    }
}
