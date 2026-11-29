package dk.dbc.promat.service.taxonomy;

import dk.dbc.promat.service.taxonomy.dto.Subject;
import dk.dbc.promat.service.taxonomy.dto.Taxonomy;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;

public class TaxonomySortingTest {

    @Test
    public void sortsAlphabeticallyByDefaultWithDanishLettersLastAndAaAsAa() {
        assertThat(sortedTitles(List.of("ramme", "geografisk sted"),
                        "Østerbro", "Aalborg", "Åbo", "Zürich", "Ærø", "Brønderslev", "aarhus"),
                contains("Brønderslev", "Zürich", "Ærø", "Østerbro", "Åbo", "Aalborg", "aarhus"));
    }

    @Test
    public void ignoresTheSortingMarkSoTitlesSortFromTheirBeginning() {
        assertThat(sortedTitles(List.of("ramme", "handlingens tid udtrykt i ord"),
                        "efterkrigstiden", "den ¤russiske revolution", "den ¤kolde krig", "den ¤amerikanske borgerkrig"),
                contains("den ¤amerikanske borgerkrig", "den ¤kolde krig", "den ¤russiske revolution", "efterkrigstiden"));
    }

    @Test
    public void sortsYearRangesChronologicallyWithBeforeChristFirstAndBroaderRangesFirst() {
        assertThat(sortedTitles(List.of("ramme", "handlingens tid udtrykt i tal"),
                        "1990-1999", "20-29", "1-9", "59-50", "boerkrigen 1899-1902", "1-999", "6999-6000",
                        "180-189", "1800-1809", "99-1", "1-99"),
                contains("6999-6000", "99-1", "59-50", "1-999", "1-99", "1-9", "20-29", "180-189",
                        "1800-1809", "1990-1999", "boerkrigen 1899-1902"));
    }

    @Test
    public void sortsRankedCategoryInFixedOrder() {
        List<String> shuffled = new ArrayList<>(TaxonomySorting.TEMPO);
        Collections.reverse(shuffled);

        assertThat(sortedTitles(List.of("fortælleteknik", "tempo"), shuffled.toArray(String[]::new)),
                contains("statisk", "dvælende", "fremadskridende", "hurtigt", "hæsblæsende"));
    }

    @Test
    public void placesUnrankedSubjectsLastInCreationOrder() {
        Taxonomy taxonomy = new Taxonomy();
        TaxonomyPopulator.populate(taxonomy, List.of(
                subject(300, "nyt ord", "fortælleteknik", "fortællerstemme"),
                subject(200, "alvidende fortæller", "fortælleteknik", "fortællerstemme"),
                subject(100, "andet nyt ord", "fortælleteknik", "fortællerstemme"),
                subject(400, "jeg-fortæller", "fortælleteknik", "fortællerstemme")));

        assertThat(titles(taxonomy, List.of("fortælleteknik", "fortællerstemme")),
                contains("jeg-fortæller", "alvidende fortæller", "andet nyt ord", "nyt ord"));
    }

    @Test
    public void breaksTiesOnIdSoDuplicateTitlesHaveAStableOrder() {
        Taxonomy taxonomy = new Taxonomy();
        TaxonomyPopulator.populate(taxonomy, List.of(
                subject(2, "kynisk", "stemning", "uhyggelig"),
                subject(3, "blodig", "stemning", "uhyggelig"),
                subject(1, "kynisk", "stemning", "uhyggelig")));

        assertThat(taxonomy.getList("stemning", "uhyggelig").stream().map(Subject::getId).toList(),
                contains(3, 1, 2));
    }

    private static List<String> sortedTitles(List<String> path, String... titles) {
        AtomicInteger id = new AtomicInteger();
        Taxonomy taxonomy = new Taxonomy();
        TaxonomyPopulator.populate(taxonomy, List.of(titles).stream()
                .map(title -> subject(id.incrementAndGet(), title, path.toArray(String[]::new)))
                .toList());
        return titles(taxonomy, path);
    }

    private static List<String> titles(Taxonomy taxonomy, List<String> path) {
        return taxonomy.getList(path.toArray(String[]::new)).stream().map(Subject::getTitle).toList();
    }

    private static Subject subject(int id, String title, String... path) {
        return new Subject().withId(id).withTitle(title).withPath(List.of(path));
    }
}
