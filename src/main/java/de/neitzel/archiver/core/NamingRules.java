package de.neitzel.archiver.core;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.Strictness;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads filename patterns and expands matched groups into suggested archive names and destinations. */
final class NamingRules {
    /** Identifier used to recognize naming rules data. */
    private static final String KEY = "namingRules";
    /** Compiled pattern for matching group in naming rules. */
    private static final Pattern GROUP = Pattern.compile("\\$\\{([^{}]+)}");
    /** JSON codec used for archive data. */
    private static final com.google.gson.Gson JSON = new GsonBuilder()
            .setStrictness(Strictness.STRICT).setPrettyPrinting().create();

    /**
     * Filename pattern with output templates for the name and destination.
     *
     * @param pattern regular expression used to match the source filename
     * @param name name used to register, select or present the item
     * @param folder folder within the current archive or mailbox scope
     */
    record Rule(Pattern pattern, String name, String folder) {}

    /**
     * Suggested archive name and destination produced by a matching rule.
     *
     * @param name name used to register, select or present the item
     * @param folder folder within the current archive or mailbox scope
     */
    record Match(String name, String folder) {}

    /**
     * Loads the import naming rules from the archive.
     *
     * @param folder local directory selected for this archive operation
     * @param inherited effective value inherited from the containing folder
     * @return effective value inherited from the containing folder
     * @throws IOException if the archive's naming configuration cannot be read or contains invalid patterns
     */
    static List<Rule> read(Path folder, List<Rule> inherited) throws IOException {
        var element = FolderRules.readJson(folder.resolve(FolderRules.FILE_NAME)).get(KEY);
        if (element == null) {
            return inherited;
        }
        try {
            return parse(element);
        } catch (IllegalArgumentException e) {
            throw new IOException("Ungültige Namensregeln in " + folder + ": " + e.getMessage(), e);
        }
    }

    /**
     * Loads naming-rule definitions for presentation in the editor.
     *
     * @param folder local directory selected for this archive operation
     * @return naming-rule definitions for presentation in the editor
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    static String readEditor(Path folder) throws IOException {
        var element = FolderRules.readJson(folder.resolve(FolderRules.FILE_NAME)).get(KEY);
        return element == null ? "" : JSON.toJson(element);
    }

    /**
     * Validates and writes the edited naming-rule definitions.
     *
     * @param folder local directory selected for this archive operation
     * @param text text to parse, index or display
     * @throws IOException if the required file cannot be accessed or its contents are invalid
     */
    static void writeEditor(Path folder, String text) throws IOException {
        var data = FolderRules.readJson(folder.resolve(FolderRules.FILE_NAME));
        if (text.isBlank()) {
            data.remove(KEY);
        } else {
            JsonElement value = JSON.fromJson(text, JsonElement.class);
            parse(value == null ? JsonNull.INSTANCE : value);
            data.add(KEY, value);
        }
        FolderRules.writeJson(folder, data);
    }

    /**
     * Selects the first naming rule whose pattern matches the supplied filename.
     *
     * @param rules configured placement or matching rules
     * @param stem filename without its final suffix
     * @return the first naming rule whose pattern matches the supplied filename
     */
    static Match match(List<Rule> rules, String stem) {
        for (var rule : rules) {
            var match = rule.pattern().matcher(stem);
            if (match.matches()) {
                return new Match(expand(rule.name(), match), expand(rule.folder(), match));
            }
        }
        return new Match(stem, "");
    }

    /**
     * Parses naming patterns and validates the associated replacement templates.
     *
     * @param data serialized values or bytes to decode
     * @return ordered results
     */
    private static List<Rule> parse(JsonElement data) {
        if (data.isJsonNull()) {
            return List.of();
        }
        if (!data.isJsonArray()) {
            throw new IllegalArgumentException("Namensregeln müssen eine JSON-Liste oder null sein.");
        }
        var result = new ArrayList<Rule>();
        for (var item : data.getAsJsonArray()) {
            if (!item.isJsonObject()) {
                throw new IllegalArgumentException("Jede Namensregel muss ein JSON-Objekt sein.");
            }
            var json = item.getAsJsonObject();
            var regex = FolderRules.string(json, "pattern", "");
            if (regex.isEmpty()) {
                throw new IllegalArgumentException("Eine Namensregel benötigt pattern.");
            }
            var rule = new Rule(Pattern.compile(regex), FolderRules.string(json, "name", ""),
                    FolderRules.string(json, "folder", ""));
            if (rule.name().isBlank() && rule.folder().isBlank()) {
                throw new IllegalArgumentException("Eine Namensregel benötigt name oder folder.");
            }
            validateGroups(rule, rule.name());
            validateGroups(rule, rule.folder());
            result.add(rule);
        }
        return List.copyOf(result);
    }

    /**
     * Checks capture-group references used by the naming template.
     *
     * @param rule folder or filename rule being evaluated
     * @param template replacement text expanded using filename captures
     */
    private static void validateGroups(Rule rule, String template) {
        var tokens = GROUP.matcher(template);
        while (tokens.find()) {
            if (!rule.pattern().namedGroups().containsKey(tokens.group(1))) {
                throw new IllegalArgumentException("Unbekannte Regex-Gruppe: " + tokens.group(1));
            }
        }
    }

    /**
     * Expands matched filename groups into the proposed destination text.
     *
     * @param template replacement text expanded using filename captures
     * @param values values to compare, convert or persist
     * @return replacement text after substituting matched filename groups
     */
    private static String expand(String template, Matcher values) {
        return GROUP.matcher(template).replaceAll(token -> {
            var value = values.group(token.group(1));
            return Matcher.quoteReplacement(value == null ? "" : value);
        });
    }

    /** Restricts construction to the static operations on this type. */
    private NamingRules() {}
}
