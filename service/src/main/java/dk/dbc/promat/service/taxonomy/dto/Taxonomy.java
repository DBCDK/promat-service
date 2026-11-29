package dk.dbc.promat.service.taxonomy.dto;

import dk.dbc.commons.jsonb.JSONBContext;
import dk.dbc.commons.jsonb.JSONBException;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Stream;

// The in-memory representation of the whole taxonomy tree that TaxonomyCache holds onto and
// TaxonomyService serves over REST. Structurally it's just a nested Map<String, Object>: each
// key is a category name, and each value is either another nested Map (a sub-category) or a
// List (a leaf category's actual subjects) - a generic, JSON-shaped tree with no dedicated
// "Category"/"Node" class of its own.
public class Taxonomy  implements Serializable {
    private static final JSONBContext JSONB_CONTEXT =  new JSONBContext();
    private Map<String, Object> root = new LinkedHashMap<>();

    // Reverse index used when saving Metakompas selections: the client sends ids, and
    // MetakompasAndBuggiTaskSelections resolves the full subject from here. The id comes from MARC x09$q and is
    // expected to be globally unique; TaxonomyPopulator skips duplicate ids while building this map.
    private final Map<Integer, Subject> byId = new LinkedHashMap<>();

    // The category tree's structure is hardcoded here, by hand - it has always been fixed
    // (confirmed against the taxonomy Kafka topic: every subject's path resolves into one of
    // these branches, none introduce a new one), so TaxonomyPopulator only ever adds SUBJECTS
    // into this fixed skeleton via put(...) below, never replaces it.
    public Taxonomy() {

        // Settings (Ramme)
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("handlingens tid udtrykt i ord", new ArrayList<>());
        settings.put("handlingens tid udtrykt i tal", new ArrayList<>());
        settings.put("geografisk sted", new ArrayList<>());
        settings.put("fiktivt sted", new ArrayList<>());
        settings.put("miljø", new ArrayList<>());
        settings.put("genre", new ArrayList<>());
        settings.put("univers", new ArrayList<>());

        // Action (Handling)
        Map<String, Object> action = new LinkedHashMap<>();
        action.put("handler om", new ArrayList<Map<String, Object>>());
        action.put("navngivet hovedperson", new ArrayList<Map<String, Object>>());

        // Narrative technique (Fortælleteknik)
        Map<String, Object> narrative = new LinkedHashMap<>();
        narrative.put("skrivestil og struktur", new ArrayList<>());
        narrative.put("fortællerstemme", new ArrayList<>());
        narrative.put("tempo", new ArrayList<>());

        // Mood (stemning)
        Map<String, Object> mood = new LinkedHashMap<>();
        mood.put("positiv", new ArrayList<>());
        mood.put("humoristisk", new ArrayList<>());
        mood.put("romantisk", new ArrayList<>());
        mood.put("erotisk", new ArrayList<>());
        mood.put("dramatisk", new ArrayList<>());
        mood.put("trist", new ArrayList<>());
        mood.put("uhyggelig", new ArrayList<>());
        mood.put("fantasifuld", new ArrayList<>());
        mood.put("tankevækkende", new ArrayList<>());

        // Consolidate
        root.put("ramme", settings);
        root.put("handling", action);
        root.put("fortælleteknik", narrative);
        root.put("stemning", mood);
    }

    public Map<String, Object> getRoot() {
        return root;
    }

    public Map<String, Object> getStructure() {
        return stripSubjects(root);
    }

    public void put(Subject subject, String... path) {
        put(subject, Arrays.asList(path));
    }

    public void put(Subject subject, List<String> path) {
        getList(path).add(subject.toHashMap());
        byId.put(subject.getId(), subject);
    }

    // subject.getPath() is populated on the returned instance (set from Kafka at parse time),
    // unlike a Subject reconstituted via getList(path)/get(path), whose path is never known.
    public Subject getById(int id) {
        return byId.get(id);
    }

    public boolean hasPath(List<String> path) {
        if(path == null || path.isEmpty()) {
            return false;
        }
        try {
            getList(path);
            return true;
        } catch(IllegalArgumentException e) {
            return false;
        }
    }

    // True for a freshly-constructed instance (TaxonomyCache's initial default) or one that
    // never received a successful sync - lets a caller distinguish "not populated yet" from "id
    // genuinely doesn't exist".
    public boolean isEmpty() {
        return byId.isEmpty();
    }

    public Subject get(String... path) {
        List<String> pathList =  new ArrayList<>(Arrays.asList(path));
        String key = pathList.removeLast();
        List<LinkedHashMap<String, Object>> s = getList(pathList);
        return s.stream().map(Subject::of)
                .filter(subject -> key.equals(subject.getTitle()))
                .findFirst()
                .orElse(null);
    }

    // Converts every entry fresh on each call, no caching - caching would mean holding both the
    // raw map and the converted Subject list per path, doubling memory. Not worth it until this
    // is shown to actually be slow.
    public List<Subject> getList(String... path) {
        List<LinkedHashMap<String, Object>> list = getList(new ArrayList<>(Arrays.asList(path)));
        return list.stream().map(Subject::of).toList();
    }

    @SuppressWarnings("unchecked")
    private List<LinkedHashMap<String, Object>> getList(List<String> path) {
        Map<String, Object> current = root;
        // IllegalArgumentException here means "path doesn't exist in the tree" - callers rely
        // on this: TaxonomyPopulator catches it to skip an unresolvable subject, and
        // TaxonomyService turns it into an HTTP 404.
        for (int i = 0; i < path.size() - 1; i++) {
            String key = path.get(i);
            Object next = current.get(key);
            if (next instanceof Map) {
                current = (Map<String, Object>) next;
            } else {
                throw new IllegalArgumentException("Invalid path: expected Map at " + key);
            }
        }

        Object target = current.get(path.getLast());
        if (target instanceof List) {
            return (List<LinkedHashMap<String, Object>>) target;
        } else {
            throw new IllegalArgumentException("Invalid path: expected List at '" + path.getLast() + "' ");
        }
    }

    // Sorts the subjects in every leaf category, using the comparator given for that category's
    // path (e.g. ["fortælleteknik", "tempo"]).
    public void sortSubjects(Function<List<String>, Comparator<Subject>> comparatorForPath) {
        forEachLeaf(root, List.of(), (path, entries) -> {
            List<Subject> sorted = entries.stream().map(Subject::of).sorted(comparatorForPath.apply(path)).toList();
            entries.clear();
            sorted.forEach(subject -> entries.add(subject.toHashMap()));
        });
    }

    // Calls action with the path and subjects of every leaf category.
    public void forEachCategory(BiConsumer<List<String>, List<Subject>> action) {
        forEachLeaf(root, List.of(), (path, entries) -> action.accept(path, entries.stream().map(Subject::of).toList()));
    }

    // Walks the tree, calling action with the path and the raw (mutable) subject list of every leaf category.
    // The casts below can't be checked at runtime, so the compiler warns. Safe to suppress: the tree
    // only holds what this class puts in it (nested maps, and lists of subject.toHashMap()).
    @SuppressWarnings("unchecked")
    private static void forEachLeaf(Map<String, Object> node, List<String> path,
                                    BiConsumer<List<String>, List<LinkedHashMap<String, Object>>> action) {
        node.forEach((key, value) -> {
            List<String> childPath = Stream.concat(path.stream(), Stream.of(key)).toList();
            if (value instanceof Map<?, ?> child) {
                forEachLeaf((Map<String, Object>) child, childPath, action);
            } else if (value instanceof List<?> leaf) {
                action.accept(childPath, (List<LinkedHashMap<String, Object>>) leaf);
            }
        });
    }

    public static Taxonomy of(String taxonomyString) throws JSONBException {
        Taxonomy taxonomy = new Taxonomy();
        taxonomy.root = JSONB_CONTEXT.unmarshall(taxonomyString, LinkedHashMap.class);
        return taxonomy;
    }

    // Recursively copies the tree, replacing every leaf subject list with an empty list -
    // i.e. keeps the category skeleton but throws away the (potentially thousands of)
    // subjects under each category. Backs getStructure()/GET taxonomy/structure, for callers
    // that just need the tree's shape (e.g. navigation) without paying to ship every subject.
    @SuppressWarnings("unchecked")
    private Map<String, Object> stripSubjects(Map<String, Object> source) {
        Map<String, Object> structure = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Map<?, ?> childMap) {
                structure.put(entry.getKey(), stripSubjects((Map<String, Object>) childMap));
            } else if (value instanceof List<?>) {
                structure.put(entry.getKey(), new ArrayList<>());
            } else {
                throw new IllegalArgumentException("Invalid taxonomy structure at '" + entry.getKey() + "'");
            }
        }
        return structure;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        Taxonomy taxonomy = (Taxonomy) o;
        return Objects.equals(root, taxonomy.root);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(root);
    }
}
