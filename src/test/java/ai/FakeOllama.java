package ai;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import lsp.Json;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/** Kleiner HTTP-Server, der die benutzten Teile der Ollama-API nachahmt. */
class FakeOllama implements AutoCloseable {

	final List<Map<?, ?>> generateRequests = new CopyOnWriteArrayList<>();
	volatile Function<Map<?, ?>, String> answer = request -> "x";
	volatile long delayMs = 0;
	private final HttpServer server;

	FakeOllama() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/api/version", e -> reply(e, "{\"version\":\"test\"}"));
		server.createContext("/api/tags", e -> reply(e, """
			{"models":[{"name":"chat:7b","size":4000000000},
			{"name":"nomic-embed","size":1},
			{"name":"coder:1.5b","size":1000000000},
			{"name":"big-cloud","size":1,"remote_host":"https://ollama.com"}]}"""));
		server.createContext("/api/show", e -> {
			String model = (String) body(e).get("model");
			String caps = model.startsWith("coder") ? "\"completion\",\"insert\""
				: model.startsWith("nomic") ? "\"embedding\"" : "\"completion\"";
			reply(e, "{\"capabilities\":[" + caps + "]}");
		});
		server.createContext("/api/generate", e -> {
			Map<?, ?> request = body(e);
			String text = "";
			if (request.containsKey("prompt")) {
				generateRequests.add(request);
				try {
					Thread.sleep(delayMs);
				} catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
				text = answer.apply(request);
			}
			reply(e, Json.write(Map.of("response", text)));
		});
		server.start();
	}

	String url() { return "http://127.0.0.1:" + server.getAddress().getPort(); }

	private static Map<?, ?> body(HttpExchange e) throws IOException {
		return (Map<?, ?>) Json.parse(new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
	}

	private static void reply(HttpExchange e, String json) throws IOException {
		byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
		e.sendResponseHeaders(200, bytes.length);
		try (var out = e.getResponseBody()) {
			out.write(bytes);
		}
	}

	@Override public void close() { server.stop(0); }
}
