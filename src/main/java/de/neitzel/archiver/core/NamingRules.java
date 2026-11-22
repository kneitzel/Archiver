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

final class NamingRules {
    private static final String KEY = "namingRules";
    private static final Pattern GROUP = Pattern.compile("\\$\\{([^{}]+)}");
    private static final com.google.gson.Gson JSON = new GsonBuilder()
            .setStrictness(Strictness.STRICT).setPrettyPrinting().create();

    record Rule(Pattern pattern, String name, String folder) {}

    record Match(String name, String folder) {}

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

    static String readEditor(Path folder) throws IOException {
        var element = FolderRules.readJson(folder.resolve(FolderRules.FILE_NAME)).get(KEY);
        return element == null ? "" : JSON.toJson(element);
    }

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

    static Match match(List<Rule> rules, String stem) {
        for (var rule : rules) {
            var match = rule.pattern().matcher(stem);
            if (match.matches()) {
                return new Match(expand(rule.name(), match), expand(rule.folder(), match));
            }
        }
        return new Match(stem, "");
    }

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

    private static void validateGroups(Rule rule, String template) {
        var tokens = GROUP.matcher(template);
        while (tokens.find()) {
            if (!rule.pattern().namedGroups().containsKey(tokens.group(1))) {
                throw new IllegalArgumentException("Unbekannte Regex-Gruppe: " + tokens.group(1));
            }
        }
    }

    private static String expand(String template, Matcher values) {
        return GROUP.matcher(template).replaceAll(token -> {
            var value = values.group(token.group(1));
            return Matcher.quoteReplacement(value == null ? "" : value);
        });
    }

    private NamingRules() {}
}
