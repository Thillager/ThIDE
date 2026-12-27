package lsp;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.jsonrpc.Launcher;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.jsonrpc.services.JsonNotification;
import org.eclipse.lsp4j.launch.LSPLauncher;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageServer;
import ui.ConsolePanel;

import java.awt.Color;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Startet einen Language-Server als externen Prozess und spricht mit ihm über
 * Eclipse LSP4J. Das Protokoll (JSON-RPC, Header, Zuordnung der Antworten)
 * übernimmt vollständig die Bibliothek; diese Klasse kümmert sich nur um den
 * Lebenszyklus des Prozesses.
 */
public class LspClient {

	private static final int PING_INTERVAL_S = 15;
	private static final int MAX_WAIT_S      = 180;

	private final String languageId;
	private final List<String> commandParts;
	private final java.io.File rootDir;
	private final ConsolePanel consolePanel;

	private Process process;
	private LanguageServer server;
	private ExecutorService executor;
	private Future<Void> listening;
	private volatile boolean alive = false;

	public LspClient(String languageId, List<String> commandParts, java.io.File rootDir, ConsolePanel consolePanel) {
		this.languageId   = languageId;
		this.commandParts = commandParts;
		this.rootDir      = rootDir;
		this.consolePanel = consolePanel;
	}

	public String getLanguageId() { return languageId; }

	public boolean isAlive() { return alive && process != null && process.isAlive(); }

	// ── Lebenszyklus ─────────────────────────────────────────────────────

	/**
	 * Startet den Server-Prozess und führt den Initialisierungs-Handshake durch.
	 *
	 * @throws IOException wenn der Start oder der Handshake fehlschlägt;
	 *                     der Client darf dann nicht verwendet werden.
	 */
	public void start() throws IOException {
		if (commandParts == null || commandParts.isEmpty())
		throw new IOException("Kein Start-Kommando für Language-Server '" + languageId + "' konfiguriert.");

		ProcessBuilder pb = new ProcessBuilder(commandParts);
		if (rootDir != null && rootDir.isDirectory()) pb.directory(rootDir);
		process = pb.start();

		Thread stderr = new Thread(this::drainStderr, "LSP-" + languageId + "-stderr");
		stderr.setDaemon(true);
		stderr.start();

		// Daemon-Threads, damit ein Server das Beenden der IDE nie verhindert
		executor = Executors.newCachedThreadPool(r -> {
				Thread t = new Thread(r, "LSP-" + languageId);
				t.setDaemon(true);
				return t;
			});
		Launcher<LanguageServer> launcher = new LSPLauncher.Builder<LanguageServer>()
			.setLocalService(new Client())
			.setRemoteInterface(LanguageServer.class)
			.setInput(process.getInputStream())
			.setOutput(process.getOutputStream())
			.setExecutorService(executor)
			.create();
		server = launcher.getRemoteProxy();
		listening = launcher.startListening();

		try {
			initialize();
			alive = true;
		} catch (IOException ex) {
			process.destroyForcibly(); // sonst läuft der Server verwaist weiter
			stopListening();
			log(ex.getMessage(), Color.RED);
			throw ex;
		}
	}

	/**
	 * JDT LS kann beim allerersten Kaltstart weit über eine Minute brauchen,
	 * deshalb 3 Minuten Gesamtzeit mit Zwischenmeldungen.
	 */
	@SuppressWarnings("deprecation") // rootUri wird von Servern weiterhin erwartet
	private void initialize() throws IOException {
		InitializeParams params = new InitializeParams();
		params.setProcessId((int) ProcessHandle.current().pid());
		params.setCapabilities(new ClientCapabilities());
		if (rootDir != null) params.setRootUri(rootDir.toURI().toString());

		if ("java".equals(languageId)) {
			// Interne JDK-Klassen nicht vorschlagen.
			params.setInitializationOptions(Map.of("settings", Map.of("java", Map.of("completion",
							Map.of("filteredTypes", List.of("sun.*", "jdk.*", "com.sun.*"))))));
		}

		CompletableFuture<InitializeResult> response = server.initialize(params);
		// Stirbt der Prozess, muss nicht auf den Timeout gewartet werden
		CompletableFuture<Object> either = CompletableFuture.anyOf(response, process.onExit());

		for (int waited = 0; waited < MAX_WAIT_S; waited += PING_INTERVAL_S) {
			try {
				if (either.get(PING_INTERVAL_S, TimeUnit.SECONDS) instanceof Process p) {
					throw new IOException("Initialisierung fehlgeschlagen: Der Language-Server wurde unerwartet "
						+ "beendet (Exit-Code " + p.exitValue() + "). Siehe die orangen Meldungen darüber.");
				}
				server.initialized(new InitializedParams());
				return;
			} catch (TimeoutException ex) {
				log("Warte auf Language-Server-Start … (" + (waited + PING_INTERVAL_S) + "s / " + MAX_WAIT_S + "s)",
					Color.ORANGE);
			} catch (ExecutionException ex) {
				throw new IOException("Initialisierung fehlgeschlagen: " + ex.getCause().getMessage(), ex);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IOException("Initialisierung abgebrochen.", ex);
			}
		}
		throw new IOException("Initialisierung fehlgeschlagen: Keine Antwort innerhalb von " + MAX_WAIT_S + "s.");
	}

	public void shutdown() {
		if (process == null) return;
		try {
			if (isAlive()) {
				server.shutdown().get(2, TimeUnit.SECONDS);
				server.exit();
				process.waitFor(1, TimeUnit.SECONDS);
			}
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		} catch (Exception ignored) {
			// Server antwortet nicht mehr -> einfach hart beenden
		} finally {
			alive = false;
			if (process.isAlive()) process.destroyForcibly();
			stopListening();
			log("Language-Server beendet.", Color.LIGHT_GRAY);
		}
	}

	private void stopListening() {
		if (listening != null) listening.cancel(true);
		if (executor != null) executor.shutdownNow();
	}

	// ── Textdokument ─────────────────────────────────────────────────────

	public void didOpen(String uri, String languageId, int version, String text) {
		notifyServer(() -> server.getTextDocumentService().didOpen(
				new DidOpenTextDocumentParams(new TextDocumentItem(uri, languageId, version, text))));
	}

	public void didChange(String uri, int version, String text) {
		// Ohne Bereich = vollständiger neuer Inhalt
		notifyServer(() -> server.getTextDocumentService().didChange(new DidChangeTextDocumentParams(
					new VersionedTextDocumentIdentifier(uri, version),
					List.of(new TextDocumentContentChangeEvent(text)))));
	}

	public void didClose(String uri) {
		notifyServer(() -> server.getTextDocumentService().didClose(
				new DidCloseTextDocumentParams(new TextDocumentIdentifier(uri))));
	}

	private void notifyServer(Runnable notification) {
		if (!isAlive()) return;
		try {
			notification.run();
		} catch (RuntimeException ex) {
			log("Nachricht an den Server fehlgeschlagen: " + ex.getMessage(), Color.ORANGE);
		}
	}

	public List<CompletionItem> requestCompletions(String uri, int line, int character, long timeoutMs) {
		if (!isAlive()) return Collections.emptyList();
		CompletableFuture<Either<List<CompletionItem>, CompletionList>> request = server.getTextDocumentService()
			.completion(new CompletionParams(new TextDocumentIdentifier(uri), new Position(line, character)));
		Either<List<CompletionItem>, CompletionList> result = await(request, timeoutMs);
		if (result == null) return Collections.emptyList();
		return result.isLeft() ? result.getLeft() : result.getRight().getItems();
	}

	/** Lädt fehlende Details (z. B. Imports) nach; liefert null, wenn das nicht klappt. */
	CompletionItem resolve(CompletionItem item) {
		if (!isAlive()) return null;
		return await(server.getTextDocumentService().resolveCompletionItem(item), 1000);
	}

	private <T> T await(CompletableFuture<T> request, long timeoutMs) {
		try {
			return request.get(timeoutMs, TimeUnit.MILLISECONDS);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		} catch (TimeoutException ex) {
			request.cancel(true); // sagt dem Server, dass die Antwort nicht mehr gebraucht wird
		} catch (ExecutionException | RuntimeException ex) {
			// keine Vorschläge
		}
		return null;
	}

	// ── Ausgabe ──────────────────────────────────────────────────────────

	private void drainStderr() {
		try (BufferedReader r = new BufferedReader(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
			String line;
			while ((line = r.readLine()) != null) {
				if (!isStartupNoise(line)) log("» " + line, Color.ORANGE);
			}
		} catch (IOException e) {
			// Prozess beendet — ignorieren
		}
	}

	/** Bekannte, harmlose Meldungen beim Start von JDT LS. Alles andere wird angezeigt. */
	private static boolean isStartupNoise(String line) {
		return line.isBlank()
		|| line.contains("Picked up JAVA_TOOL_OPTIONS")
		|| line.contains("Using incubator modules")
		|| line.contains("org.apache.aries.spifly")
		|| line.startsWith("INFORMATION: Registered provider")
		|| line.contains("terminally deprecated method in sun.misc.Unsafe")
		|| line.contains("sun.misc.Unsafe::")
		|| line.contains("Please consider reporting this to the maintainers");
	}

	private void log(String msg, Color color) {
		if (consolePanel != null) consolePanel.log("[LSP:" + languageId + "] " + msg + "\n", color);
	}

	/** Was der Server an die IDE schickt. Nicht genutzte Meldungen werden bewusst verworfen. */
	private class Client implements LanguageClient {
		@Override public void telemetryEvent(Object object) {}
		@Override public void publishDiagnostics(PublishDiagnosticsParams diagnostics) {}
		@Override public void logMessage(MessageParams message) {}

		@Override public void showMessage(MessageParams message) {
			log(message.getMessage(), Color.ORANGE);
		}

		@Override public CompletableFuture<MessageActionItem> showMessageRequest(ShowMessageRequestParams request) {
			return CompletableFuture.completedFuture(null);
		}

		@Override public CompletableFuture<List<Object>> configuration(ConfigurationParams params) {
			return CompletableFuture.completedFuture(Collections.nCopies(params.getItems().size(), null));
		}

		@Override public CompletableFuture<Void> registerCapability(RegistrationParams params) {
			return CompletableFuture.completedFuture(null);
		}

		@Override public CompletableFuture<Void> unregisterCapability(UnregistrationParams params) {
			return CompletableFuture.completedFuture(null);
		}

		@Override public CompletableFuture<Void> createProgress(WorkDoneProgressCreateParams params) {
			return CompletableFuture.completedFuture(null);
		}

		@Override public void notifyProgress(ProgressParams params) {}

		// Eigene Meldungen von JDT LS
		@JsonNotification("language/status")
		public void languageStatus(Object status) {}

		@JsonNotification("language/progressReport")
		public void languageProgress(Object progress) {}

		@JsonNotification("language/eventNotification")
		public void languageEvent(Object event) {}
	}
}
