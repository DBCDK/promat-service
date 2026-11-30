package dk.dbc.promat.service.api;

import dk.dbc.promat.service.dto.BuggiOption;
import dk.dbc.promat.service.dto.BuggiOptionGroup;
import dk.dbc.promat.service.dto.BuggiSelectionRequest;
import dk.dbc.promat.service.dto.ServiceErrorCode;
import dk.dbc.promat.service.taskdata.BuggiSelectionEntry;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public class BuggiVocabulary {
    // The value range a reviewer can choose from per group, as in metakompasset: the scales
    // (Fortælleteknik) 1-5, moods and themes 0-5. On save, 0 is allowed for every option and means
    // "no value": not chosen for moods and themes, not filled in yet for the scales - so a draft can be
    // saved. 0 is never registered; the scales must have a value of at least minValue before the
    // selection is registered.
    private static final Group READABILITY = new Group("fortaelleteknik", "Fortælleteknik (læsbarhed)", 1, 5);
    private static final Group MOOD = new Group("stemning", "Stemning", 0, 5);
    private static final Group THEME = new Group("tema", "Tema", 0, 5);

    // Option keys are part of the API contract used by PUT /tasks/{taskId}/reading-experience/child, and
    // group keys of GET /buggi/options. Keep existing keys stable, also when an option or a group is
    // renamed; add new options with new keys. The list order is the display order.
    private static final List<Option> OPTIONS = List.of(
            new Option("kort-lang", READABILITY, "kort/lang", "s"),
            new Option("let-svaer", READABILITY, "let/svær", "s"),
            new Option("tekst-tegninger", READABILITY, "tekst/tegninger", "s"),
            new Option("virkelighed-fantasi", READABILITY, "virkelighed/fantasi", "u"),
            new Option("rar", MOOD, "rar", "n"),
            new Option("sjov", MOOD, "sjov", "n"),
            new Option("romantisk", MOOD, "romantisk", "n"),
            new Option("spaendende", MOOD, "spændende", "n"),
            new Option("trist", MOOD, "trist", "n"),
            new Option("uhyggelig", MOOD, "uhyggelig", "n"),
            new Option("tankevaekkende", MOOD, "tankevækkende", "n"),
            new Option("dyr", THEME, "dyr", "e"),
            new Option("sport", THEME, "sport", "e"),
            new Option("venskaber", THEME, "venskaber", "e"),
            new Option("mit-liv", THEME, "mit liv", "e"),
            new Option("ud-i-fremtiden", THEME, "ud i fremtiden", "e"),
            new Option("skaeve-karakterer", THEME, "skæve karakterer", "e"),
            new Option("den-store-verden", THEME, "den store verden", "e"),
            new Option("fantasy", THEME, "fantasy", "e"),
            new Option("gys", THEME, "gys", "e"),
            new Option("eventyrlig", THEME, "eventyrlig", "e"),
            new Option("action", THEME, "action", "e"),
            new Option("gaming", THEME, "gaming", "e")
    );

    private static final Map<String, Option> OPTIONS_BY_KEY = OPTIONS.stream()
            .collect(Collectors.toUnmodifiableMap(Option::key, Function.identity()));

    private BuggiVocabulary() {
    }

    public static List<BuggiOptionGroup> groups() {
        Map<Group, List<BuggiOption>> optionsByGroup = new LinkedHashMap<>();
        for(Option option : OPTIONS) {
            optionsByGroup.computeIfAbsent(option.group(), group -> new ArrayList<>())
                    .add(new BuggiOption(option.key(), option.name(), option.subfieldCode()));
        }
        return optionsByGroup.entrySet().stream()
                .map(entry -> new BuggiOptionGroup(entry.getKey().key(), entry.getKey().name(), entry.getKey().minValue(),
                        entry.getKey().maxValue(), List.copyOf(entry.getValue())))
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
        Group group = option.group();
        // 0 = no value, allowed on save for every group (see the ranges above)
        if(request.value() == null || request.value() < 0 || request.value() > group.maxValue()) {
            throw new ServiceErrorException(String.format("Buggi option %s has invalid value %s - must be 0-%d",
                    option.key(), request.value(), group.maxValue()))
                    .withHttpStatus(400)
                    .withCode(ServiceErrorCode.INVALID_REQUEST)
                    .withCause("Invalid buggi value");
        }
        // Fragile due to key, name and subfieldCode all being String: the record's positional
        // constructor gives the compiler no way to catch them being swapped here.
        return new BuggiSelectionEntry(option.key(), option.name(), option.subfieldCode(), request.value());
    }

    // The options that must have a value of at least their group's minValue before the selection is
    // registered (the scales), named for an error message.
    public static List<String> missingRequiredValues(List<BuggiSelectionEntry> entries) {
        Set<Option> filled = new HashSet<>();
        for(BuggiSelectionEntry entry : entries) {
            Option option = entry.key() == null ? null : OPTIONS_BY_KEY.get(entry.key());
            if(option != null && entry.value() != null && entry.value() >= option.group().minValue()) {
                filled.add(option);
            }
        }
        List<String> missing = new ArrayList<>();
        for(Option option : OPTIONS) {
            if(option.group().minValue() > 0 && !filled.contains(option)) {
                missing.add(option.name());
            }
        }
        return missing;
    }

    private record Group(String key, String name, int minValue, int maxValue) {
    }

    private record Option(String key, Group group, String name, String subfieldCode) {
    }
}
