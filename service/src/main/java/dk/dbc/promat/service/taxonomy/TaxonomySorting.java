package dk.dbc.promat.service.taxonomy;

import dk.dbc.promat.service.taxonomy.dto.Subject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.text.Collator;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Decides the order of the subjects within each leaf category of the taxonomy tree. Subjects
// arrive from Kafka in no meaningful order, so the tree is sorted once per sync, after
// TaxonomyPopulator has placed everything (see Taxonomy.sortSubjects).
//
// Three strategies:
// - ALPHABETICAL (default): Danish alphabetical order. Works for any subject without knowing it in advance.
// - CHRONOLOGICAL: for "handlingens tid udtrykt i tal", parses the year ranges.
// - ranked: a fixed order decided by the editors (the old Metakompas also showed these categories in a
//   fixed order instead of alphabetically). Subjects not in the list (e.g. added later) are placed after
//   the ranked ones in creation order (id), as the old Metakompas did with new records.
//
// Every comparator ends with id as tie-breaker, so the order is fully deterministic across pods.
public final class TaxonomySorting {
    private static final Logger LOGGER = LoggerFactory.getLogger(TaxonomySorting.class);

    // Standard Danish collation: Æ, Ø, Å after Z, and "Aa" sorted as "Å" (Aalborg after Ærø).
    // Unlike the old Metakompas, which sorted "Aa" as A.
    private static final Collator DANISH = Collator.getInstance(Locale.of("da", "DK"));

    static final Comparator<Subject> BY_ID = Comparator.comparingInt(Subject::getId);

    static final Comparator<Subject> ALPHABETICAL =
            Comparator.comparing((Subject subject) -> sortKey(subject.getTitle()), DANISH).thenComparing(BY_ID);

    // A range "a-b" with a > b is before Christ (e.g. "59-50"), otherwise after (e.g. "1990-1999").
    // At most 9 digits, so parsing can't overflow - longer numbers are treated as plain text.
    private static final Pattern YEAR_RANGE = Pattern.compile("(\\d{1,9})-(\\d{1,9})");

    // Titles that aren't a plain year range (e.g. "boerkrigen 1899-1902") go last, alphabetically
    static final Comparator<Subject> CHRONOLOGICAL = Comparator
            .comparing((Subject subject) -> YearRange.parse(subject.getTitle()),
                    Comparator.nullsLast(Comparator.comparingLong(YearRange::start)
                            // broader range first: 1-999, 1-99, 1-9
                            .thenComparing(Comparator.comparingLong(YearRange::length).reversed())))
            .thenComparing(ALPHABETICAL);

    static final List<String> TEMPO = List.of(
            "statisk",
            "dvælende",
            "fremadskridende",
            "hurtigt",
            "hæsblæsende");

    static final List<String> FORTAELLERSTEMME = List.of(
            "jeg-fortæller",
            "3. person-fortæller",
            "alvidende fortæller",
            "skiftende synsvinkler");

    static final List<String> SKRIVESTIL_OG_STRUKTUR = List.of(
            "almindeligt sprog",
            "lettilgængeligt sprog",
            "nøgternt sprog",
            "detaljeret sprog",
            "krævende sprog",
            "eksperimenterende sprog",
            "poetisk sprog",
            "gammeldags sprog",
            "opremsende sprog",
            "korte kapitler",
            "mange korte sætninger",
            "mange indskudte sætninger",
            "meget dialog",
            "mange metaforer",
            "mange ord på andre sprog",
            "fodnoter",
            "stort persongalleri",
            "dialekt",
            "slang",
            "ordløs",
            "handling på flere niveauer",
            "bevidsthedsstrøm",
            "spring i tid",
            "åben slutning",
            "lukket slutning");

    static final Map<List<String>, Comparator<Subject>> BY_PATH = Map.of(
            List.of("fortælleteknik", "tempo"), ranked(TEMPO),
            List.of("fortælleteknik", "fortællerstemme"), ranked(FORTAELLERSTEMME),
            List.of("fortælleteknik", "skrivestil og struktur"), ranked(SKRIVESTIL_OG_STRUKTUR),
            List.of("ramme", "handlingens tid udtrykt i tal"), CHRONOLOGICAL);

    private TaxonomySorting() {
    }

    public static Comparator<Subject> comparatorFor(List<String> path) {
        return BY_PATH.getOrDefault(path, ALPHABETICAL);
    }

    // Logs subjects in a ranked category that aren't in its list, so someone notices and can
    // decide where they belong. They are still shown, just last.
    public static void logUnranked(List<String> path, List<Subject> subjects) {
        if (BY_PATH.get(path) instanceof Ranked ranked) {
            subjects.stream()
                    .filter(subject -> !ranked.contains(subject))
                    .forEach(subject -> LOGGER.warn("Taxonomy subject '{}' (id {}) in {} has no fixed position - placed last",
                            subject.getTitle(), subject.getId(), String.join(" > ", path)));
        }
    }

    static Comparator<Subject> ranked(List<String> titles) {
        return new Ranked(titles);
    }

    // The ¤ marks a sorting point in the records ("den ¤kolde krig"). It is ignored, so the
    // title is sorted from its beginning (under D), as in the old Metakompas.
    static String sortKey(String title) {
        return title.replace("¤", "");
    }

    // Matched on title rather than id: titles are what the editors curate, and ids do change when
    // a record is recreated ("slang" was id 5617 in the old Metakompas, now 132019266).
    private static final class Ranked implements Comparator<Subject> {
        private final Map<String, Integer> rank = new HashMap<>();
        private final Comparator<Subject> comparator;

        private Ranked(List<String> titles) {
            for (int i = 0; i < titles.size(); i++) {
                rank.put(titles.get(i), i);
            }
            comparator = Comparator.comparingInt((Subject subject) -> rank.getOrDefault(sortKey(subject.getTitle()), Integer.MAX_VALUE))
                    .thenComparing(BY_ID);
        }

        private boolean contains(Subject subject) {
            return rank.containsKey(sortKey(subject.getTitle()));
        }

        @Override
        public int compare(Subject a, Subject b) {
            return comparator.compare(a, b);
        }
    }

    // start is negative before Christ: "6999-6000" -> -6999, "1990-1999" -> 1990
    private record YearRange(long start, long length) {
        static YearRange parse(String title) {
            Matcher matcher = YEAR_RANGE.matcher(title);
            if (!matcher.matches()) {
                return null;
            }
            long from = Long.parseLong(matcher.group(1));
            long to = Long.parseLong(matcher.group(2));
            return from > to ? new YearRange(-from, from - to) : new YearRange(from, to - from);
        }
    }
}
