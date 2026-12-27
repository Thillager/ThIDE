package ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AiTest {

	@TempDir Path dir;

	@Test
	void listsOnlyDownloadedTextModelsBestFirst() throws Exception {
		try (FakeOllama fake = new FakeOllama()) {
			List<OllamaClient.Model> models = new OllamaClient(fake.url()).listSuitableModels();
			assertEquals(List.of("coder:1.5b", "chat:7b"), models.stream().map(OllamaClient.Model::name).toList());
			assertEquals("chat:7b", AiService.choose(models, "chat:7b").name());
			assertEquals("coder:1.5b", AiService.choose(models, "weg").name());
		}
	}

	@Test
	void readsOllamaHost() {
		assertEquals("http://127.0.0.1:11434", OllamaClient.baseUrlFrom(null));
		assertEquals("http://127.0.0.1:11434", OllamaClient.baseUrlFrom("0.0.0.0"));
		assertEquals("http://box:8000", OllamaClient.baseUrlFrom("box:8000"));
		assertEquals("https://box:443", OllamaClient.baseUrlFrom("https://box:443/"));
	}

	@Test
	void cleansModelAnswers() {
		assertEquals("return a + b;", Suggester.clean("```java\nreturn a + b;\n```", "int f() {\n    ", "\n}", false));
		assertEquals("\n    x++;", Suggester.clean("\n    x++;\n}", "while (true) {", "\n}\n", false));
		assertEquals("\n    x++;", Suggester.clean("\n    x++;\n    y++;", "while (true) {", "\n}\n", true));
		assertEquals("\"hi\"", Suggester.clean("System.out.println(\"hi\");", "  System.out.println(", ");\n", true));
		assertEquals("", Suggester.clean("<|endoftext|>", "a", "", false));
	}

	@Test
	void neverLetsOllamaFallBackToChatAndDropsExplanations() {
		var model = new OllamaClient.Model("coder", 1, List.of("completion", "insert"));
		var body = Suggester.request(model, "A.java", "class A {}\npub", "", Suggester.variants(1).get(0), 1);
		assertEquals("\n", body.get("suffix"));
		assertTrue(Suggester.isProse("The provided Java code is a main class", "pub", "A.java"));
		assertTrue(Suggester.isProse("1. **Environment Check**", "", "A.java"));
		assertFalse(Suggester.isProse("lic static void main(String[] args) {", "pub", "A.java"));
		assertFalse(Suggester.isProse("This method returns the sum", "// ", "A.java"));
	}

	@Test
	void addsOnlyMissingUnambiguousImports() throws Exception {
		Path src = Files.createDirectories(dir.resolve("src/util"));
		Files.writeString(src.resolve("Helper.java"), "package util;\npublic class Helper {}\n");
		File main = dir.resolve("src/Main.java").toFile();
		ImportResolver r = new ImportResolver(main, TypeIndex.forProjectOf(main));

		String source = "package app;\n\nimport java.util.Map;\n\nclass Main {}\n";
		assertEquals(List.of("import java.util.List;", "import java.util.ArrayList;", "import util.Helper;"),
			r.missingJavaImports(source,
				"List<String> a = new ArrayList<>(); Helper.run(); Map<Integer, Math> m; // Scanner\n\"Random\""));
		assertTrue(r.missingJavaImports("import java.util.*;\nclass Main {}", "List<String> a;").isEmpty());
		assertTrue(r.missingJavaImports("class Main<T> { class List {} }", "List a; T b; x.Scanner c;").isEmpty());
		assertEquals(source.indexOf("class"), ImportResolver.javaImportOffset(source) + 1);
	}

	@Test
	void addsPythonModuleImports() {
		assertEquals(List.of("import math"), ImportResolver.missingPythonImports("x = 1\n", "math.sqrt(x)"));
		assertTrue(ImportResolver.missingPythonImports("import os\n", "os.getcwd() # sys.argv").isEmpty());
		assertTrue(ImportResolver.missingPythonImports("def f(json):\n", "json.items()").isEmpty());
		assertEquals(10, ImportResolver.pythonImportOffset("import os\nprint()\n"));
	}
}
