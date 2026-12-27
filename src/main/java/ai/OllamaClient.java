package ai;

import lsp.Json;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Schmaler Client für die lokale HTTP-API von Ollama. Alle Aufrufe blockieren - nie auf dem EDT verwenden. */
public class OllamaClient {

	/** Ein heruntergeladenes Modell samt den Fähigkeiten, die Ollama dafür meldet. */
	public record Model(String name, long sizeBytes, List<String> capabilities) {

		/** Kann das Modell Code an der Cursor-Position einfüllen (fill-in-the-middle)? */
		public boolean supportsInsert() { return capabilities.contains("insert"); }

		public boolean supportsThinking() { return capabilities.contains("thinking"); }

		/** Reine Embedding-Modelle können keinen Text erzeugen. Ohne Angaben (altes Ollama) entscheidet der Name. */
		public boolean isSuitable() {
			if (!capabilities.isEmpty()) return capabilities.contains("completion");
			return !name.toLowerCase().contains("embed");
		}

		public String label() {
			String size = sizeBytes > 0 ? String.format(java.util.Locale.GERMANY, " · %.1f GB", sizeBytes / 1e9) : "";
			return name + size + (supportsInsert() ? " · empfohlen (Code-Einfüllen)" : " · eingeschränkt geeignet");
		}
	}

	private final URI base;
	private final HttpClient http = HttpClient.newBuilder()
		.version(HttpClient.Version.HTTP_1_1)
		.proxy(HttpClient.Builder.NO_PROXY)
		.connectTimeout(Duration.ofSeconds(2))
		.build();

	public OllamaClient(String baseUrl) {
		this.base = URI.create(baseUrl);
	}

	/** Wertet OLLAMA_HOST so aus wie Ollama selbst ("host", "host:port" oder ganze URL). */
	static String baseUrlFrom(String ollamaHost) {
		if (ollamaHost == null || ollamaHost.isBlank()) return "http://127.0.0.1:11434";
		String h = ollamaHost.trim().replaceAll("/+$", "");
		if (!h.contains("://")) {
			if (h.startsWith(":")) h = "127.0.0.1" + h;
			if (!h.matches(".*:\\d+$")) h = h + ":11434";
			h = "http://" + h;
		}
		return h.replace("://0.0.0.0", "://127.0.0.1");
	}

	public boolean isLocal() {
		String host = base.getHost();
		return host != null && (host.equals("127.0.0.1") || host.equalsIgnoreCase("localhost") || host.equals("[::1]"));
	}

	public boolean isReachable() {
		try {
			send(request("/api/version", Duration.ofSeconds(2)).GET().build());
			return true;
		} catch (IOException e) {
			return false;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	/**
	 * Alle lokal heruntergeladenen Modelle, die Text erzeugen können; FIM-fähige
	 * zuerst, innerhalb der Gruppen die kleineren (schnelleren) zuerst.
	 * Cloud-Modelle werden ausgelassen: sie sind nicht heruntergeladen und
	 * würden den Quelltext an einen fremden Server schicken.
	 */
	public List<Model> listSuitableModels() throws IOException, InterruptedException {
		Map<?, ?> tags = object(send(request("/api/tags", Duration.ofSeconds(10)).GET().build()));
		List<Model> result = new ArrayList<>();
		if (!(tags.get("models") instanceof List<?> models)) return result;

		for (Object o : models) {
			if (!(o instanceof Map<?, ?> m) || !(m.get("name") instanceof String name)) continue;
			if (m.get("remote_host") != null || m.get("remote_model") != null
				|| name.endsWith("-cloud") || name.endsWith(":cloud")) continue;
			long size = m.get("size") instanceof Number n ? n.longValue() : 0;
			Model model = new Model(name, size, capabilities(name));
			if (model.isSuitable()) result.add(model);
		}
		result.sort(Comparator.comparing((Model m) -> !m.supportsInsert()).thenComparingLong(Model::sizeBytes));
		return result;
	}

	private List<String> capabilities(String model) throws InterruptedException {
		try {
			Map<?, ?> info = object(post("/api/show", Map.of("model", model), Duration.ofSeconds(10)));
			List<String> result = new ArrayList<>();
			if (info.get("capabilities") instanceof List<?> list) {
				for (Object c : list) result.add(String.valueOf(c));
			}
			return result;
		} catch (IOException e) {
			return List.of();
		}
	}

	/** Lädt das Modell schon einmal in den Speicher, damit der erste Vorschlag nicht so lange dauert. */
	public void preload(String model) throws IOException, InterruptedException {
		post("/api/generate", Map.of("model", model, "keep_alive", "10m"), Duration.ofMinutes(3));
	}

	/** Gibt den Speicher des Modells sofort wieder frei. */
	public void unload(String model) throws IOException, InterruptedException {
		post("/api/generate", Map.of("model", model, "keep_alive", 0), Duration.ofSeconds(5));
	}

	/** Führt eine Anfrage an /api/generate (ohne Streaming) aus und liefert den erzeugten Text. */
	public String generate(Map<String, Object> body) throws IOException, InterruptedException {
		Map<String, Object> copy = new LinkedHashMap<>(body);
		copy.put("stream", false);
		Object response = object(post("/api/generate", copy, Duration.ofSeconds(90))).get("response");
		return response instanceof String s ? s : "";
	}

	private String post(String path, Map<String, Object> body, Duration timeout) throws IOException, InterruptedException {
		return send(request(path, timeout)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(Json.write(body), StandardCharsets.UTF_8))
			.build());
	}

	private HttpRequest.Builder request(String path, Duration timeout) {
		return HttpRequest.newBuilder(URI.create(base + path)).timeout(timeout);
	}

	private String send(HttpRequest request) throws IOException, InterruptedException {
		HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (response.statusCode() != 200) {
			throw new IOException("Ollama antwortet mit HTTP " + response.statusCode() + ": " + response.body().strip());
		}
		return response.body();
	}

	private static Map<?, ?> object(String json) throws IOException {
		try {
			if (Json.parse(json) instanceof Map<?, ?> map) return map;
		} catch (RuntimeException e) {
			throw new IOException("Unlesbare Antwort von Ollama", e);
		}
		throw new IOException("Unerwartete Antwort von Ollama");
	}
}
