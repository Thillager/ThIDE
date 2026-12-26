package lsp;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimaler Language-Server für Tests, läuft als eigener Prozess.
 * Der Modus (erstes Argument) steuert das Verhalten: "ok", "init-error" oder "crash".
 */
public class FakeLspServer {

    private static final Map<String, Object> documents = new LinkedHashMap<>();

    public static void main(String[] args) throws IOException {
        String mode = args.length > 0 ? args[0] : "ok";
        if (mode.equals("crash")) System.exit(3);

        InputStream in = System.in;
        String header;
        while ((header = readLine(in)) != null) {
            int length = Integer.parseInt(header.substring(header.indexOf(':') + 1).trim());
            readLine(in); // Leerzeile
            Map<?, ?> msg = (Map<?, ?>) Json.parse(new String(in.readNBytes(length), StandardCharsets.UTF_8));
            handle(mode, msg);
        }
    }

    private static void handle(String mode, Map<?, ?> msg) {
        Object id = msg.get("id");
        String method = (String) msg.get("method");
        Map<?, ?> params = (Map<?, ?>) msg.get("params");
        switch (method) {
            case "initialize" -> {
                if (mode.equals("init-error")) send(id, "error", Map.of("code", -1.0, "message", "kaputt"));
                else send(id, "result", Map.of("capabilities", Map.of()));
            }
            case "textDocument/didOpen" -> {
                Map<?, ?> doc = (Map<?, ?>) params.get("textDocument");
                documents.put((String) doc.get("uri"), doc.get("text"));
            }
            case "textDocument/didChange" -> {
                Map<?, ?> doc = (Map<?, ?>) params.get("textDocument");
                Map<?, ?> change = (Map<?, ?>) ((List<?>) params.get("contentChanges")).get(0);
                documents.put((String) doc.get("uri"), change.get("text"));
            }
            case "textDocument/didClose" ->
                documents.remove((String) ((Map<?, ?>) params.get("textDocument")).get("uri"));
            case "textDocument/completion" -> {
                Object uri = ((Map<?, ?>) params.get("textDocument")).get("uri");
                String text = String.valueOf(documents.get(uri));
                // "echo" liefert den Server-Stand des Dokuments zurück.
                send(id, "result", Map.of("items", List.of(
                        Map.of("label", "echo", "insertText", "echo", "detail", text),
                        Map.of("label", "snippet", "insertText", "foo(${1:wert})$0"),
                        Map.of("label", "edit", "textEdit", Map.of("newText", "ausTextEdit")))));
            }
            case "completionItem/resolve" -> {
                Map<String, Object> start = Map.of("line", 0.0, "character", 0.0);
                send(id, "result", Map.of("additionalTextEdits", List.of(Map.of(
                        "range", Map.of("start", start, "end", start), "newText", "import a.B;\n"))));
            }
            case "shutdown" -> send(id, "result", Map.of());
            case "exit" -> System.exit(0);
            default -> { }
        }
    }

    private static void send(Object id, String key, Object value) {
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("jsonrpc", "2.0");
        msg.put("id", id);
        msg.put(key, value);
        byte[] body = Json.write(msg).getBytes(StandardCharsets.UTF_8);
        System.out.print("Content-Length: " + body.length + "\r\n\r\n");
        System.out.write(body, 0, body.length);
        System.out.flush();
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') return sb.toString().trim();
            sb.append((char) c);
        }
        return null;
    }
}