package dk.dbc.promat.service.dto;

// One selectable Buggi option exposed by GET /buggi/options. The key is stable across changes to the name.
public record BuggiOption(String key, String name, String marcSubfieldCode) {
}
