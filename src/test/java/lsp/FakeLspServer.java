package lsp;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.ResponseErrorException;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.jsonrpc.messages.ResponseError;
import org.eclipse.lsp4j.jsonrpc.messages.ResponseErrorCode;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageServer;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.eclipse.lsp4j.services.WorkspaceService;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimaler Language-Server für Tests, läuft als eigener Prozess.
 * Der Modus (erstes Argument) steuert das Verhalten: "ok", "init-error" oder "crash".
 */
public class FakeLspServer implements LanguageServer, TextDocumentService, WorkspaceService {

    private final Map<String, String> documents = new ConcurrentHashMap<>();
    private final String mode;

    private FakeLspServer(String mode) { this.mode = mode; }

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "ok";
        if (mode.equals("crash")) System.exit(3);
        LSPLauncher.createServerLauncher(new FakeLspServer(mode), System.in, System.out).startListening().get();
    }

    @Override public CompletableFuture<InitializeResult> initialize(InitializeParams params) {
        if (mode.equals("init-error")) {
            return CompletableFuture.failedFuture(new ResponseErrorException(
                    new ResponseError(ResponseErrorCode.InternalError, "kaputt", null)));
        }
        return CompletableFuture.completedFuture(new InitializeResult(new ServerCapabilities()));
    }

    @Override public CompletableFuture<Object> shutdown() { return CompletableFuture.completedFuture(null); }
    @Override public void exit() { System.exit(0); }
    @Override public TextDocumentService getTextDocumentService() { return this; }
    @Override public WorkspaceService getWorkspaceService() { return this; }

    @Override public void didOpen(DidOpenTextDocumentParams p) {
        documents.put(p.getTextDocument().getUri(), p.getTextDocument().getText());
    }

    @Override public void didChange(DidChangeTextDocumentParams p) {
        documents.put(p.getTextDocument().getUri(), p.getContentChanges().get(0).getText());
    }

    @Override public void didClose(DidCloseTextDocumentParams p) {
        documents.remove(p.getTextDocument().getUri());
    }

    @Override public void didSave(DidSaveTextDocumentParams p) {}
    @Override public void didChangeConfiguration(DidChangeConfigurationParams p) {}
    @Override public void didChangeWatchedFiles(DidChangeWatchedFilesParams p) {}

    @Override
    public CompletableFuture<Either<List<CompletionItem>, CompletionList>> completion(CompletionParams p) {
        // "echo" liefert den Server-Stand des Dokuments zurück.
        CompletionItem echo = new CompletionItem("echo");
        echo.setDetail(String.valueOf(documents.get(p.getTextDocument().getUri())));
        CompletionItem snippet = new CompletionItem("snippet");
        snippet.setInsertText("foo(${1:wert})$0");
        CompletionItem edit = new CompletionItem("edit");
        Position zero = new Position(0, 0);
        edit.setTextEdit(Either.forLeft(new TextEdit(new Range(zero, zero), "ausTextEdit")));
        return CompletableFuture.completedFuture(
                Either.forRight(new CompletionList(false, List.of(echo, snippet, edit))));
    }

    @Override public CompletableFuture<CompletionItem> resolveCompletionItem(CompletionItem item) {
        Position zero = new Position(0, 0);
        item.setAdditionalTextEdits(List.of(new TextEdit(new Range(zero, zero), "import a.B;\n")));
        return CompletableFuture.completedFuture(item);
    }
}
