package dk.dbc.promat.service.api;

import dk.dbc.promat.service.dto.BuggiOption;
import dk.dbc.promat.service.dto.BuggiSelectionRequest;
import dk.dbc.promat.service.dto.ServiceErrorCode;
import dk.dbc.promat.service.taskdata.BuggiSelectionEntry;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public class BuggiVocabulary {
    // The value range a reviewer can choose from per option, as in metakompasset: the scales
    // (Fortælleteknik) 1-5, moods and themes 0-5. On save, 0 is allowed for every option and means
    // "no value": not chosen for moods and themes, not filled in yet for the scales - so a draft can be
    // saved. 0 is never registered; the scales must have a value of at least minValue before the
    // selection is registered.
    private static final int SCALE_MIN = 1;
    private static final int SCALE_MAX = 5;
    private static final int TAG_MIN = 0;
    private static final int TAG_MAX = 5;

    // Option names must match the original data exactly and must never be changed - they are used to
    // pair with existing data. Keys are derived from the names (lowercase, æ→ae, ø→oe, å→aa, space and
    // '/' → '-') and are part of the API contract for PUT /tasks/{taskId}/reading-experience/child and
    // GET /buggi/options. Only add new options; never rename or reuse existing ones. The list order is
    // the display order, but this can be changed. The purpose of keys is to enable overwriting of
    // names in a frontend.
    private static final List<Option> OPTIONS = List.of(
            new Option("kort-lang", "kort/lang", "s", SCALE_MIN, SCALE_MAX),
            new Option("let-svaer", "let/svær", "s", SCALE_MIN, SCALE_MAX),
            new Option("tekst-tegninger", "tekst/tegninger", "s", SCALE_MIN, SCALE_MAX),
            new Option("virkelig-fantasi", "virkelig/fantasi", "u", SCALE_MIN, SCALE_MAX),
            new Option("rar", "rar", "n", TAG_MIN, TAG_MAX),
            new Option("sjov", "sjov", "n", TAG_MIN, TAG_MAX),
            new Option("romantisk", "romantisk", "n", TAG_MIN, TAG_MAX),
            new Option("spaendende", "spændende", "n", TAG_MIN, TAG_MAX),
            new Option("trist", "trist", "n", TAG_MIN, TAG_MAX),
            new Option("uhyggelig", "uhyggelig", "n", TAG_MIN, TAG_MAX),
            new Option("tankevaekkende", "tankevækkende", "n", TAG_MIN, TAG_MAX),
            new Option("dyr", "dyr", "e", TAG_MIN, TAG_MAX),
            new Option("sport", "sport", "e", TAG_MIN, TAG_MAX),
            new Option("venskaber", "venskaber", "e", TAG_MIN, TAG_MAX),
            new Option("mit-liv", "mit liv", "e", TAG_MIN, TAG_MAX),
            new Option("ud-i-fremtiden", "ud i fremtiden", "e", TAG_MIN, TAG_MAX),
            new Option("skaeve-karakterer", "skæve karakterer", "e", TAG_MIN, TAG_MAX),
            new Option("den-store-verden", "den store verden", "e", TAG_MIN, TAG_MAX),
            new Option("fantasy", "fantasy", "e", TAG_MIN, TAG_MAX),
            new Option("gys", "gys", "e", TAG_MIN, TAG_MAX),
            new Option("eventyrlig", "eventyrlig", "e", TAG_MIN, TAG_MAX),
            new Option("action", "action", "e", TAG_MIN, TAG_MAX),
            new Option("gaming", "gaming", "e", TAG_MIN, TAG_MAX)
    );

    private static final Map<String, Option> OPTIONS_BY_KEY = OPTIONS.stream()
            .collect(Collectors.toUnmodifiableMap(Option::key, Function.identity()));

    private BuggiVocabulary() {
    }

    public static List<BuggiOption> options() {
        return OPTIONS.stream()
                .map(option -> new BuggiOption(option.key(), option.name(), option.subfieldCode(),
                        option.minValue(), option.maxValue()))
                .toList();
    }

    public static BuggiSelectionEntry resolve(BuggiSelectionRequest request) throws ServiceErrorException {
        Option option = request == null || request.key() == null ? null : OPTIONS_BY_KEY.get(request.key());
        if(option == null) {
            throw new ServiceErrorException(String.format("Buggi option key %s does not exist",
                    request == null ? null : request.key()))
                    .withHttpStatus(400)
                    .withCode(ServiceErrorCode.INVALID_REQUEST)
                    .withCause("Invalid buggi option");
        }
        // 0 = no value, allowed on save for every option (see the ranges above)
        if(request.value() == null || request.value() < 0 || request.value() > option.maxValue()) {
            throw new ServiceErrorException(String.format("Buggi option %s has invalid value %s - must be 0-%d",
                    option.key(), request.value(), option.maxValue()))
                    .withHttpStatus(400)
                    .withCode(ServiceErrorCode.INVALID_REQUEST)
                    .withCause("Invalid buggi value");
        }
        // Fragile due to key, name and subfieldCode all being String: the record's positional
        // constructor gives the compiler no way to catch them being swapped here.
        return new BuggiSelectionEntry(option.key(), option.name(), option.subfieldCode(), request.value());
    }

    // The options that must have a value of at least their minValue before the selection is
    // registered (the scales), named for an error message.
    public static List<String> missingRequiredValues(List<BuggiSelectionEntry> entries) {
        Set<Option> filled = new HashSet<>();
        for(BuggiSelectionEntry entry : entries) {
            Option option = entry.key() == null ? null : OPTIONS_BY_KEY.get(entry.key());
            if(option != null && entry.value() != null && entry.value() >= option.minValue()) {
                filled.add(option);
            }
        }
        List<String> missing = new ArrayList<>();
        for(Option option : OPTIONS) {
            if(option.minValue() > 0 && !filled.contains(option)) {
                missing.add(option.name());
            }
        }
        return missing;
    }

    private record Option(String key, String name, String subfieldCode, int minValue, int maxValue) {
    }
}
