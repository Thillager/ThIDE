package lsp;

import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.TextEdit;
import org.fife.ui.autocomplete.Completion;
import org.fife.ui.autocomplete.DefaultCompletionProvider;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import javax.swing.SwingUtilities;
import java.io.File;
import java.util.List;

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
            assertEquals("import a.B;\nB", apply(new CompletionItem("B"), client, "B"));
        } finally {
            client.shutdown();
        }
    }

    @Test
    void severalEditsKeepTheirPositions() {
        CompletionItem item = item(edit(0, 0, "x"), edit(1, 0, "y\r\n"));
        assertEquals("xa\ny\nb", apply(item, null, "a\nb"));
    }

    @Test
    void invalidRangeLeavesDocumentUnchanged() {
        CompletionItem item = item(edit(99, 0, "x"));
        assertEquals("a", apply(item, null, "a"));
    }

    private static TextEdit edit(int line, int character, String text) {
        Position pos = new Position(line, character);
        return new TextEdit(new Range(pos, pos), text);
    }

    private static CompletionItem item(TextEdit... edits) {
        CompletionItem item = new CompletionItem("B");
        item.setAdditionalTextEdits(List.of(edits));
        return item;
    }

    private static String apply(CompletionItem item, LspClient client, String content) {
        RSyntaxTextArea area = new RSyntaxTextArea(content);
        new LspCompletion(new DefaultCompletionProvider(), "B", null, item, client, area).applyAdditionalEdits();
        return area.getText();
    }
}