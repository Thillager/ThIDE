package lsp;

import ui.ConsolePanel;

import javax.swing.SwingUtilities;
import java.awt.Color;
import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Zentrale Stelle, die dafür sorgt, dass Language-Server-Prozesse
 * ausschließlich existieren, wenn der Nutzer den LSP-Modus in den
 * Einstellungen aktiviert hat:
 *
 *  - Ist der Modus AUS, ruft niemand requestAsync() auf -> kein
 *    Server-Prozess läuft, kein zusätzlicher Ressourcenverbrauch.
 *  - Ist der Modus AN und eine passende Datei wird geöffnet, wird die
 *    Beschaffung/Installation (siehe LspProvisioner - vollautomatisch,
 *    ohne jede Eingabe) und der Start des Servers in einem
 *    Hintergrund-Thread angestoßen, damit die Oberfläche währenddessen
 *    nicht einfriert. Der Editor-Tab arbeitet bis dahin ganz normal mit
 *    der wortbasierten Vervollständigung weiter und wird automatisch auf
 *    LSP hochgestuft, sobald der Server bereitsteht (siehe
 *    EditorManager.upgradeTabsForLanguage).
 *  - Pro Sprache läuft höchstens ein Server-Prozess, auch wenn mehrere
 *    Dateien derselben Sprache gleichzeitig geöffnet werden
 *    (computeIfAbsent auf der Provisioning-Future).
 *  - Wird der Modus wieder ausgeschaltet oder TIDE beendet, werden alle
 *    laufenden bzw. noch in Arbeit befindlichen Server sofort über
 *    shutdownAll() beendet bzw. abgebrochen.
 */
public final class LspManager {

    private static final LspManager INSTANCE = new LspManager();
    public static LspManager getInstance() { return INSTANCE; }

    private final Map<String, LspClient> clients = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<LspClient>> provisioning = new ConcurrentHashMap<>();

    /**
     * FIX Bug 4: Volatile flag gesetzt während shutdownAll() läuft.
     * Verhindert, dass ein gleichzeitig fertigwerdendes provisionAndStart()
     * einen neuen Client in die (gerade geleerte) clients-Map einträgt,
     * der dann nie mehr erreichbar wäre und als Zombie-Prozess läuft.
     */
    private volatile boolean shuttingDown = false;

    private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "LSP-Provisioner");
        t.setDaemon(true);
        return t;
    });

    private LspManager() {}

    /** Liefert einen bereits laufenden Client für die Sprache, oder null, wenn (noch) keiner läuft. Blockiert nie. */
    public LspClient getIfRunning(String languageId) {
        LspClient existing = clients.get(languageId);
        return (existing != null && existing.isAlive()) ? existing : null;
    }

    /**
     * Stößt – falls nötig – die automatische Beschaffung/Installation und
     * den Start des Language-Servers für die angegebene Sprache im
     * Hintergrund an und ruft onReady auf dem EDT auf, sobald ein
     * lauffähiger Client bereitsteht. Läuft bereits ein Client, wird
     * onReady sofort (asynchron) aufgerufen. Schlägt die Beschaffung fehl
     * (kein Internet, nicht unterstütztes System, …), wird onReady NICHT
     * aufgerufen – der Aufrufer bleibt in diesem Fall beim bisherigen
     * Vervollständigungsmodus.
     */
    public void requestAsync(String languageId, File rootDir, ConsolePanel consolePanel, Consumer<LspClient> onReady) {
        // FIX Bug 4: Keine neuen Anfragen annehmen, während shutdownAll läuft.
        if (shuttingDown) return;

        LspClient existing = clients.get(languageId);
        if (existing != null && existing.isAlive()) {
            SwingUtilities.invokeLater(() -> onReady.accept(existing));
            return;
        }

        CompletableFuture<LspClient> future = provisioning.computeIfAbsent(languageId,
            lang -> CompletableFuture.supplyAsync(() -> provisionAndStart(lang, rootDir, consolePanel), executor));

        future.whenComplete((client, error) -> {
            provisioning.remove(languageId);

            // FIX Bug 4: Falls shutdownAll() während der Bereitstellung gerufen
            // wurde, den soeben gestarteten Client sofort wieder beenden und
            // nicht in die clients-Map eintragen.
            if (shuttingDown) {
                if (client != null) client.shutdown();
                return;
            }

            if (client != null && client.isAlive()) {
                clients.put(languageId, client);
                SwingUtilities.invokeLater(() -> onReady.accept(client));
            } else {
                // FIX Bug 3: Klaren Hinweis ausgeben, dass und wie ein erneuter
                // Versuch ausgelöst werden kann. Ohne diesen Hinweis bemerkt der
                // Nutzer nicht, dass er im Wortvervollständigungs-Modus verblieben
                // ist, und weiß nicht, was er tun soll.
                if (consolePanel != null) {
                    consolePanel.log(
                        "[LSP] Bereitstellung des Language-Servers für '" + languageId + "' fehlgeschlagen. "
                        + "Datei schließen und erneut öffnen, um es noch einmal zu versuchen.\n",
                        Color.ORANGE);
                }
            }
        });
    }

    private LspClient provisionAndStart(String languageId, File rootDir, ConsolePanel consolePanel) {
        // FIX Bug 4: Abbruch, falls shutdownAll() bereits aufgerufen wurde,
        // während dieser Thread auf den Thread-Pool gewartet hat.
        if (shuttingDown) return null;

        List<String> command = switch (languageId) {
            case "java"   -> LspProvisioner.ensureJava(consolePanel);
            case "python" -> LspProvisioner.ensurePython(consolePanel);
            default       -> null;
        };
        if (command == null) return null;

        try {
            LspClient client = new LspClient(languageId, command, rootDir, consolePanel);
            client.start(); // wirft IOException bei fehlgeschlagenem Handshake
            if (consolePanel != null) {
                consolePanel.log("[LSP] Language-Server für '" + languageId + "' bereit.\n", Color.CYAN);
            }
            return client;
        } catch (Exception ex) {
            // LspClient.initialize() hat den genauen Grund bereits geloggt.
            // Hier kein weiteres Log, damit die Meldung nicht doppelt erscheint.
            // whenComplete() gibt anschließend den Retry-Hinweis aus.
            return null;
        }
    }

    /**
     * Beendet sofort alle laufenden Language-Server-Prozesse und bricht
     * laufende Beschaffungen ab.
     *
     * FIX Bug 4: shuttingDown-Flag verhindert, dass gleichzeitig
     * fertigwerdende provisionAndStart()-Aufrufe neue Clients in die
     * bereits geleerte Map eintragen.
     */
    public synchronized void shutdownAll() {
        shuttingDown = true;
        try {
            for (LspClient client : clients.values()) {
                client.shutdown();
            }
            clients.clear();
            for (CompletableFuture<LspClient> f : provisioning.values()) {
                f.cancel(true);
            }
            provisioning.clear();
        } finally {
            shuttingDown = false;
        }
    }

    public boolean hasActiveClients() {
        return !clients.isEmpty();
    }
}