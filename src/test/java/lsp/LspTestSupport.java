package lsp;

import java.io.File;
import java.net.URISyntaxException;
import java.util.List;

final class LspTestSupport {

    private LspTestSupport() {}

    /** Client, der den FakeLspServer mit der laufenden JVM startet. */
    static LspClient client(String mode) {
        String java = new File(System.getProperty("java.home"), "bin/java").getPath();
        String classPath = String.join(File.pathSeparator,
                location(FakeLspServer.class),
                location(org.eclipse.lsp4j.services.LanguageServer.class),
                location(org.eclipse.lsp4j.jsonrpc.Launcher.class),
                location(com.google.gson.Gson.class));
        return new LspClient("test", List.of(java, "-cp", classPath, "lsp.FakeLspServer", mode), null, null);
    }

    private static String location(Class<?> type) {
        try {
            return new File(type.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath();
        } catch (URISyntaxException ex) {
            throw new IllegalStateException(ex);
        }
    }
}