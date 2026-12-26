package lsp;

import org.fife.ui.autocomplete.Completion;
import org.fife.ui.autocomplete.DefaultCompletionProvider;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import javax.swing.SwingUtilities;
import java.io.File;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class LspCompletionProviderTest {

    @Test
    void completionRightAfterTypingWorksOnEventThread() throws Exception {
        LspClient client = LspTestSupport.client("ok");
        client.start();
        try {
            SwingUtilities.invokeAndWait(() -> {
                RSyntaxTextArea area = new RSyntaxTextArea("a");
                LspCompletionProvider provider =
                        new LspCompletionProvider(client, area, new File("Test.java"), "java");
                area.append("b"); // Debounce-Timer läuft noch
                List<Completion> result = provider.getCompletions(area);
                // Die Autocomplete-Bibliothek sortiert die Vorschläge alphabetisch.
                assertEquals(List.of("ausTextEdit", "echo", "foo(wert)"),
                        result.stream().map(Completion::getReplacementText).toList());
                // Die letzte Änderung muss beim Server angekommen sein.
                assertEquals("ab", ((LspCompletion) result.get(1)).getShortDescription());
                provider.close();
                assertTrue(provider.getCompletions(area).isEmpty());
            });
        } finally {
            client.shutdown();
        }
    }

    @Test
    void missingImportIsResolvedAndInserted() throws Exception {
        LspClient client = LspTestSupport.client("ok");
        client.start();
        try {
            assertEquals("import a.B;\nB", apply(Map.of("label", "B"), client, "B"));
        } finally {
            client.shutdown();
        }
    }

    @Test
    void severalEditsKeepTheirPositions() {
        Map<String, Object> item = Map.of("additionalTextEdits",
                List.of(edit(0, 0, "x"), edit(1, 0, "y\r\n")));
        assertEquals("xa\ny\nb", apply(item, null, "a\nb"));
    }

    @Test
    void invalidRangeLeavesDocumentUnchanged() {
        Map<String, Object> item = Map.of("additionalTextEdits", List.of(edit(99, 0, "x")));
        assertEquals("a", apply(item, null, "a"));
    }

    private static Map<String, Object> edit(int line, int character, String text) {
        Map<String, Object> pos = Map.of("line", (double) line, "character", (double) character);
        return Map.of("range", Map.of("start", pos, "end", pos), "newText", text);
    }

    private static String apply(Map<String, Object> item, LspClient client, String content) {
        RSyntaxTextArea area = new RSyntaxTextArea(content);
        new LspCompletion(new DefaultCompletionProvider(), "B", null, item, client, area).applyAdditionalEdits();
        return area.getText();
    }
}