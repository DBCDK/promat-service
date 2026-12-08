package dk.dbc.promat.service.dto;

// One selectable Buggi option exposed by GET /buggi/options. The key is stable across changes to the name.
// minValue/maxValue is the value range a reviewer can choose from; 0 (where allowed) means "not chosen".
public record BuggiOption(String key, String name, String marcSubfieldCode, Integer minValue, Integer maxValue) {
}
