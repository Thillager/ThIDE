package ai;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;

/**
 * Verwaltet Ollama für den KI-Modus: findet und startet den Server bei Bedarf
 * und beendet ihn wieder - aber nur, wenn ThIDE ihn selbst gestartet hat.
 */
public final class AiService {

	private static final AiService INSTANCE = new AiService(
		new OllamaClient(OllamaClient.baseUrlFrom(System.getenv("OLLAMA_HOST"))));

	public static AiService getInstance() { return INSTANCE; }

	private static final int START_TIMEOUT_S = 30;

	private final OllamaClient client;
	private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
		Thread t = new Thread(r, "KI");
		t.setDaemon(true);
		return t;
	});

	private Process ownServer;
	private volatile OllamaClient.Model activeModel;
	private String preparing;
	private String lastWanted;
	/** Wird bei jedem shutdown() erhöht, damit ältere Hintergrundaufgaben nichts mehr ändern. */
	private volatile int generation;

	AiService(OllamaClient client) {
		this.client = client;
		Runtime.getRuntime().addShutdownHook(new Thread(this::stopOwnServer, "KI-Ende"));
	}

	public OllamaClient client() { return client; }

	/** Das einsatzbereite Modell, oder null, solange noch keines vorbereitet ist. */
	public OllamaClient.Model activeModel() { return activeModel; }

	ExecutorService executor() { return executor; }

	/** Sorgt dafür, dass der Ollama-Server erreichbar ist. Blockiert. */
	public synchronized void ensureRunning() throws IOException, InterruptedException {
		if (client.isReachable()) return;
		if (!client.isLocal()) {
			throw new IOException("Der in OLLAMA_HOST eingetragene Server ist nicht erreichbar.");
		}
		if (ownServer == null || !ownServer.isAlive()) {
			File binary = findOllama(System.getenv("PATH"), System.getProperty("os.name"),
				System.getenv("LOCALAPPDATA"), System.getProperty("user.home"));
			if (binary == null) {
				throw new IOException("Ollama wurde nicht gefunden. Bitte von https://ollama.com installieren.");
			}
			ownServer = new ProcessBuilder(binary.getAbsolutePath(), "serve")
				.redirectOutput(ProcessBuilder.Redirect.DISCARD)
				.redirectError(ProcessBuilder.Redirect.DISCARD)
				.start();
		}
		for (int i = 0; i < START_TIMEOUT_S * 4; i++) {
			if (client.isReachable()) return;
			if (!ownServer.isAlive()) break;
			Thread.sleep(250);
		}
		stopOwnServer();
		throw new IOException("Ollama konnte nicht gestartet werden.");
	}

	/** Server starten (falls nötig) und geeignete Modelle ermitteln. Blockiert. */
	public List<OllamaClient.Model> loadModels() throws IOException, InterruptedException {
		ensureRunning();
		return client.listSuitableModels();
	}

	/** Nimmt das gewünschte Modell, sonst das erste (= bestgeeignete) der Liste. */
	static OllamaClient.Model choose(List<OllamaClient.Model> models, String wanted) {
		for (OllamaClient.Model m : models) {
			if (m.name().equals(wanted)) return m;
		}
		return models.isEmpty() ? null : models.get(0);
	}

	/**
	 * Bereitet im Hintergrund Server und Modell vor. Mehrfache Aufrufe für
	 * dasselbe Modell (ein Aufruf pro Editor-Tab) lösen nur eine Vorbereitung aus.
	 *
	 * @param log erhält Meldung und ein Kennzeichen, ob es ein Problem ist
	 */
	public void prepareAsync(String wantedModel, BiConsumer<String, Boolean> log) {
		int requested = generation;
		executor.execute(() -> prepare(wantedModel, log, requested));
	}

	private void prepare(String wantedModel, BiConsumer<String, Boolean> log, int requested) {
		String key = requested + ":" + wantedModel;
		synchronized (executor) {
			OllamaClient.Model current = activeModel;
			if (current != null && wantedModel.equals(lastWanted)) return;
			if (key.equals(preparing)) return;
			preparing = key;
		}
		try {
			OllamaClient.Model model = choose(loadModels(), wantedModel);
			if (requested != generation) return;
			if (model == null) {
				log.accept("Kein geeignetes Modell heruntergeladen. Beispiel: ollama pull qwen2.5-coder:1.5b-base", true);
				return;
			}
			if (!wantedModel.isBlank() && !model.name().equals(wantedModel)) {
				log.accept("Modell '" + wantedModel + "' ist nicht mehr vorhanden, nutze '" + model.name() + "'.", true);
			}
			log.accept("Lade Modell '" + model.name() + "' …", false);
			client.preload(model.name());
			if (requested != generation) return;
			OllamaClient.Model previous = activeModel;
			activeModel = model;
			synchronized (executor) { lastWanted = wantedModel; }
			if (previous != null && !previous.name().equals(model.name())) client.unload(previous.name());
			log.accept("Modell '" + model.name() + "' ist bereit.", false);
		} catch (IOException e) {
			log.accept(e.getMessage() + " Bis dahin nur Wortvervollständigung.", true);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} finally {
			synchronized (executor) {
				if (key.equals(preparing)) preparing = null;
			}
			// shutdown() kam während der Vorbereitung: nichts zurücklassen.
			if (requested != generation) stopOwnServer();
		}
	}

	/** Nach einem Fehler: Modell vergessen, damit prepareAsync() Server und Modell neu prüft. */
	public void forgetModel() { activeModel = null; }

	/** Modell entladen und den selbst gestarteten Server beenden. Blockiert kurz, daher im Hintergrund. */
	public void shutdownAsync() {
		int stopped = ++generation;
		OllamaClient.Model model = activeModel;
		activeModel = null;
		executor.execute(() -> {
			if (stopped != generation) return; // inzwischen wieder eingeschaltet
			try {
				if (model != null) client.unload(model.name());
			} catch (IOException e) {
				// Server schon weg: dann ist auch nichts mehr geladen
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			if (stopped == generation) stopOwnServer();
		});
	}

	/** Beim Beenden der IDE: sofort den eigenen Serverprozess samt Kindprozessen stoppen. */
	public synchronized void stopOwnServer() {
		if (ownServer == null) return;
		ownServer.descendants().forEach(ProcessHandle::destroy);
		ownServer.destroy();
		ownServer = null;
	}

	/** Sucht die ollama-Programmdatei im PATH und an den üblichen Installationsorten. */
	static File findOllama(String path, String osName, String localAppData, String home) {
		boolean windows = osName != null && osName.toLowerCase().startsWith("windows");
		String exe = windows ? "ollama.exe" : "ollama";
		List<File> candidates = new ArrayList<>();
		if (path != null) {
			for (String dir : path.split(File.pathSeparator)) {
				if (!dir.isBlank()) candidates.add(new File(dir, exe));
			}
		}
		if (windows) {
			if (localAppData != null) candidates.add(new File(localAppData, "Programs/Ollama/" + exe));
		} else {
			// Grafisch gestartete Programme (v. a. macOS) haben oft nur einen kurzen PATH.
			for (String dir : new String[] {"/usr/local/bin", "/usr/bin", "/opt/homebrew/bin",
					"/Applications/Ollama.app/Contents/Resources", home + "/.local/bin"}) {
				candidates.add(new File(dir, exe));
			}
		}
		return candidates.stream().filter(f -> f.isFile() && f.canExecute()).findFirst().orElse(null);
	}
}
