package de.neitzel.archiver.ui;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Joins the packaged Maven dependency tree with the reviewed project and license notices.
 *
 * @param version Archiver version from the root of the Maven tree
 * @param entries individual modules with their resolved versions and notices
 */
record ProjectCredits(String version, List<Entry> entries) {
    /**
     * A project may supply several artifacts or be present in several versions.
     *
     * @param name project display name
     * @param license applicable license notice
     * @param url project home page
     */
    record Project(String name, String license, String url) {}

    /**
     * One line of the project list.
     *
     * @param project project and licensing information
     * @param module artifact name or Java runtime description
     * @param version resolved Maven or Java runtime version
     * @param development whether used only during development or testing
     */
    record Entry(Project project, String module, String version, boolean development) {}

    /**
     * Groups modules by project name for one tab, retaining each module's own version and license.
     *
     * @param development whether to include only development and test dependencies
     * @return projects in alphabetical order with their modules sorted by name
     */
    Map<String, List<Entry>> projects(boolean development) {
        return entries.stream().filter(entry -> entry.development == development)
                .collect(Collectors.groupingBy(entry -> entry.project.name,
                        () -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER), Collectors.toList()));
    }

    /**
     * Fields consumed from the JSON output of Maven's dependency tree goal.
     *
     * @param groupId Maven group
     * @param artifactId module identifier
     * @param version resolved version
     * @param scope effective dependency scope
     * @param children transitive dependencies, absent for leaves
     */
    private record Artifact(String groupId, String artifactId, String version, String scope, List<Artifact> children) {
        /**
         * Traverses all descendants, including runtime modules reached through a test dependency.
         *
         * @return dependencies excluding this node
         */
        Stream<Artifact> dependencies() {
            if (children == null) return Stream.empty();
            return children.stream().flatMap(child -> Stream.concat(Stream.of(child), child.dependencies()));
        }
    }

    /**
     * Reads the application version and resolves each dependency to its notice.
     *
     * @return complete list, without duplicate platform variants of JavaFX
     * @throws IOException if a resource or project notice is missing
     */
    static ProjectCredits load() throws IOException {
        var root = new Gson().fromJson(resource("dependencies.json"), Artifact.class);
        var projects = new HashMap<String, Project>();
        for (String line : resource("projects.tsv").lines().toList()) {
            if (line.startsWith("#") || line.isBlank()) continue;
            var fields = line.split("\t");
            var project = new Project(fields[2], fields[3], fields[4]);
            for (String module : fields[1].split(" ")) projects.put(fields[0] + ":" + module, project);
        }

        var entries = new HashSet<Entry>();
        for (var artifact : root.dependencies().toList()) {
            String id = artifact.groupId + ":" + artifact.artifactId;
            var project = projects.get(id);
            if (project == null) throw new IOException("Fehlender Lizenzhinweis für " + id);
            boolean development = artifact.scope.equals("test") || artifact.scope.equals("provided");
            entries.add(new Entry(project, artifact.artifactId, artifact.version, development));
        }
        entries.add(new Entry(new Project("OpenJDK", "GPL-2.0 mit Classpath Exception", "https://openjdk.org/"),
                System.getProperty("java.vendor") + " · Java-Laufzeit", Runtime.version().toString(), false));
        return new ProjectCredits(root.version, entries.stream()
                .sorted(Comparator.comparing(Entry::module).thenComparing(Entry::version)).toList());
    }

    /**
     * Reads a bundled UTF-8 notice or build resource.
     *
     * @param name classpath location relative to this package or absolute
     * @return unmodified resource contents
     * @throws IOException if the file is absent or unreadable
     */
    static String resource(String name) throws IOException {
        try (var input = ProjectCredits.class.getResourceAsStream(name)) {
            if (input == null) throw new IOException("Datei fehlt: " + name);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
