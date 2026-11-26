package com.novaris.lifesimulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Guards two structural promises with a plain source scan (no extra dependency, no database):
 *
 * <ol>
 * <li><b>Layering</b> of the modular monolith: controller -> service -> repository -> entity, with DTOs and entities not
 * depending on anything above them.</li>
 * <li><b>Independence</b>: the core product has no technical or business dependency on the separate Codegeist /
 * Business Teams / Jira project.</li>
 * </ol>
 *
 * A violation names the file and the offending line so it can be fixed (or the rule consciously changed here).
 */
class ArchitectureRulesTests {

	private static final Path MAIN_JAVA = Path.of("src", "main", "java");
	private static final Pattern IMPORT = Pattern.compile("^import\\s+(?:static\\s+)?(com\\.novaris\\.lifesimulator\\.[\\w.]+);", Pattern.MULTILINE);
	private static final String ROOT = "com.novaris.lifesimulator.";

	private static List<Path> javaFilesIn(String subPackage) throws IOException {
		Path dir = MAIN_JAVA.resolve(ROOT.replace('.', '/')).resolve(subPackage.replace('.', '/'));
		assertTrue(Files.isDirectory(dir), "Expected package directory " + dir.toAbsolutePath());
		try (Stream<Path> files = Files.walk(dir)) {
			return files.filter(p -> p.toString().endsWith(".java")).toList();
		}
	}

	/** Internal imports (project classes) of a source file. */
	private static List<String> projectImports(Path file) throws IOException {
		String source = Files.readString(file);
		List<String> imports = new ArrayList<>();
		Matcher m = IMPORT.matcher(source);
		while (m.find()) {
			imports.add(m.group(1));
		}
		return imports;
	}

	private static List<String> violations(String fromPackage, String... forbiddenPackages) throws IOException {
		List<String> found = new ArrayList<>();
		for (Path file : javaFilesIn(fromPackage)) {
			for (String imported : projectImports(file)) {
				for (String forbidden : forbiddenPackages) {
					if (imported.startsWith(ROOT + forbidden + ".")) {
						found.add(file.getFileName() + " (" + fromPackage + ") imports " + imported);
					}
				}
			}
		}
		return found;
	}

	@Test
	void controllers_depend_on_services_not_on_repositories() throws IOException {
		assertEquals(List.of(), violations("controller", "repository"));
	}

	@Test
	void services_do_not_depend_on_controllers() throws IOException {
		assertEquals(List.of(), violations("service", "controller"));
	}

	@Test
	void repositories_only_know_entities() throws IOException {
		assertEquals(List.of(), violations("repository", "controller", "service", "dto"));
	}

	@Test
	void entities_do_not_depend_on_any_upper_layer() throws IOException {
		assertEquals(List.of(), violations("entity", "controller", "service", "repository", "dto"));
	}

	@Test
	void dtos_do_not_depend_on_controllers_services_or_repositories() throws IOException {
		assertEquals(List.of(), violations("dto", "controller", "service", "repository"));
	}

	@Test
	void the_security_package_does_not_depend_on_controllers() throws IOException {
		assertEquals(List.of(), violations("security", "controller"));
	}

	/* ---------- independence from the separate Codegeist / Business Teams / Jira project ---------- */

	private static final Pattern FORBIDDEN_TERMS =
			Pattern.compile("jira|atlassian|codegeist|business[ _-]?teams?", Pattern.CASE_INSENSITIVE);

	private static List<String> forbiddenTermHits(Path root) throws IOException {
		if (!Files.exists(root)) {
			return List.of();
		}
		List<String> hits = new ArrayList<>();
		try (Stream<Path> files = Files.walk(root)) {
			for (Path file : files.filter(Files::isRegularFile).filter(ArchitectureRulesTests::isTextSource).toList()) {
				String content = Files.readString(file);
				Matcher m = FORBIDDEN_TERMS.matcher(content);
				if (m.find()) {
					hits.add(file + " mentions '" + m.group().toLowerCase(Locale.ROOT) + "'");
				}
			}
		}
		return hits;
	}

	private static boolean isTextSource(Path file) {
		String name = file.getFileName().toString();
		return name.endsWith(".java") || name.endsWith(".yaml") || name.endsWith(".yml") || name.endsWith(".properties")
				|| name.endsWith(".xml") || name.endsWith(".sql") || name.endsWith(".json") || name.endsWith(".ts")
				|| name.endsWith(".tsx");
	}

	@Test
	void the_backend_has_no_dependency_on_the_codegeist_business_teams_or_jira_project() throws IOException {
		List<String> hits = new ArrayList<>();
		hits.addAll(forbiddenTermHits(Path.of("src", "main")));
		hits.addAll(forbiddenTermHits(Path.of("pom.xml")));
		assertEquals(List.of(), hits);
	}

	@Test
	void the_database_schema_and_migrations_are_independent() throws IOException {
		List<String> hits = new ArrayList<>();
		hits.addAll(forbiddenTermHits(Path.of("..", "database", "schema.sql")));
		hits.addAll(forbiddenTermHits(Path.of("..", "database", "migrations")));
		assertEquals(List.of(), hits);
	}

	@Test
	void the_frontend_sources_and_manifest_are_independent() throws IOException {
		List<String> hits = new ArrayList<>();
		hits.addAll(forbiddenTermHits(Path.of("..", "frontend", "src")));
		hits.addAll(forbiddenTermHits(Path.of("..", "frontend", "package.json")));
		assertEquals(List.of(), hits);
	}
}
