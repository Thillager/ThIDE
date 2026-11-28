package lsp;

import ui.ConsolePanel;

import java.awt.Color;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
* Beschafft und installiert Language-Server bei Bedarf vollautomatisch im
* Hintergrund – der Nutzer muss dafür nichts eintragen, herunterladen oder
* manuell installieren:
*
*  - Python: legt einmalig eine eigene, isolierte virtuelle Umgebung unter
*            ~/.tide/lsp/python-venv an (python3 -m venv …) und installiert
*            darin "python-lsp-server" via pip. Eine eigene venv wird
*            bewusst verwendet, weil viele aktuelle Linux-Distributionen
*            (PEP 668, "externally-managed-environment") ein einfaches
*            "pip install --user" verweigern; in einer venv gibt es diese
*            Einschränkung nicht.
*
*  - Java:   lädt den offiziellen Eclipse JDT Language Server
*            (jdt-language-server-latest.tar.gz, die von den jdtls-Machern
*            selbst dokumentierte stabile Download-Adresse) einmalig nach
*            ~/.tide/lsp/jdtls herunter und entpackt ihn dort mit
*            TarExtractor.
*
* Beide Installationen werden unter ~/.tide/lsp gecacht: Bei jedem
* weiteren Aufruf wird zuerst geprüft, ob bereits eine funktionierende
* Installation existiert – es wird nur dann etwas heruntergeladen bzw.
* installiert, wenn das nicht der Fall ist.
*
* Diese Klasse läuft ausschließlich in einem Hintergrund-Thread (siehe
* LspManager.requestAsync) – Downloads/Installationen können je nach
* Internetverbindung mehrere Sekunden bis wenige Minuten dauern und
* dürfen daher nicht den EDT blockieren.
*/
public final class LspProvisioner {

	private static final String JDTLS_DOWNLOAD_URL =
	"https://download.eclipse.org/jdtls/snapshots/jdt-language-server-latest.tar.gz";

	private LspProvisioner() {}

	private static File cacheRoot() {
		return new File(System.getProperty("user.home"), ".tide" + File.separator + "lsp");
	}

	// ── Python ───────────────────────────────────────────────────────────

	public static List<String> ensurePython(ConsolePanel consolePanel) {
		File venvDir = new File(cacheRoot(), "python-venv");
		File venvPython = venvPythonExecutable(venvDir);

		if (venvPython.isFile() && isPylspAvailable(venvPython)) {
			return List.of(venvPython.getAbsolutePath(), "-m", "pylsp");
		}

		String baseInterpreter = findExecutable("python3", "python", "py");
		if (baseInterpreter == null) {
			log(consolePanel, "python", "Keine Python-Installation gefunden (python3/python/py im PATH) - intelligente Python-Vervollständigung nicht verfügbar.");
			return null;
		}

		if (!venvPython.isFile()) {
			log(consolePanel, "python", "Richte einmalig eine eigene, isolierte Python-Umgebung unter " + venvDir + " ein …");
			if (!runProcess(consolePanel, "python", List.of(baseInterpreter, "-m", "venv", venvDir.getAbsolutePath()))) {
				log(consolePanel, "python", "Anlegen der virtuellen Umgebung fehlgeschlagen.");
				return null;
			}
		}
		if (!venvPython.isFile()) {
			log(consolePanel, "python", "Virtuelle Umgebung konnte nicht erstellt werden (python-Interpreter fehlt in " + venvDir + ").");
			return null;
		}

		log(consolePanel, "python", "Installiere python-lsp-server (einmalig, danach nicht mehr nötig) …");
		boolean ok = runProcess(consolePanel, "python",
			List.of(venvPython.getAbsolutePath(), "-m", "pip", "install", "--quiet", "python-lsp-server"));
		if (!ok || !isPylspAvailable(venvPython)) {
			log(consolePanel, "python", "Installation von python-lsp-server fehlgeschlagen (kein Internetzugang?) - falle auf Wortvervollständigung zurück.");
			return null;
		}

		log(consolePanel, "python", "python-lsp-server erfolgreich installiert.");
		return List.of(venvPython.getAbsolutePath(), "-m", "pylsp");
	}

	private static File venvPythonExecutable(File venvDir) {
		boolean windows = isWindows();
		return windows ? new File(venvDir, "Scripts" + File.separator + "python.exe")
		: new File(venvDir, "bin" + File.separator + "python");
	}

	private static boolean isPylspAvailable(File pythonExe) {
		return runProcessSilent(List.of(pythonExe.getAbsolutePath(), "-c", "import pylsp"));
	}

	// ── Java ─────────────────────────────────────────────────────────────

	/** JDT LS erfordert mindestens Java 17. */
	private static final int JDTLS_MIN_JAVA_VERSION = 17;

	public static List<String> ensureJava(ConsolePanel consolePanel) {
		// Minimalcheck: Wenn die laufende JVM jünger als 17 ist, gibt es
		// auf diesem System mit Sicherheit keine geeignete JVM für JDT LS.
		// (findCompatibleJvm würde dasselbe Ergebnis liefern, aber so
		// erscheint gleich eine verständliche Meldung.)
		int javaVersion = currentJavaMajorVersion();
		if (javaVersion < JDTLS_MIN_JAVA_VERSION) {
			log(consolePanel, "java",
				"Java " + JDTLS_MIN_JAVA_VERSION + "+ wird für den Java-Language-Server benötigt, "
				+ "aber die aktuelle JVM ist Version " + javaVersion + ". "
				+ "Bitte Java 21 installieren (z. B. 'sudo apt install openjdk-21-jdk').");
			return null;
		}
		// Wenn die laufende JVM zu NEU ist (> JDTLS_MAX_JAVA_VERSION), sucht
		// findCompatibleJvm automatisch nach einer kompatiblen älteren JVM.

		File installDir = new File(cacheRoot(), "jdtls");
		File launcher = findJdtlsLauncher(installDir);

		if (launcher == null) {
			if (!downloadAndExtractJdtls(installDir, consolePanel)) {
				return null;
			}
			launcher = findJdtlsLauncher(installDir);
		}
		if (launcher == null) {
			log(consolePanel, "java", "Java-Language-Server konnte nicht gefunden werden (Entpacken fehlgeschlagen oder unerwartetes Archivlayout).");
			return null;
		}
		if (!launcher.canExecute()) launcher.setExecutable(true, false);

		File dataDir = new File(cacheRoot(), "jdtls-workspace");
		dataDir.mkdirs();

		// Das jdtls-Wrapper-Skript führt eine eigene Java-Versionspr üfung durch
		// und bricht mit Exit-Code 13 ab, wenn die gefundene JVM außerhalb seines
		// hartkodierten Bereichs liegt — selbst wenn wir --java-executable übergeben,
		// ignoriert es das Flag beim Versionscheck in manchen Versionen.
		// Lösung: Wrapper-Skript komplett umgehen und den Equinox-Launcher-JAR
		// direkt mit der kompatiblen JVM aufrufen. Das ist die Methode, die auch
		// das Skript intern verwendet, nur ohne seinen Versionscheck.
		File javaExe   = findCompatibleJvm(consolePanel);
		File launcherJar = findJdtlsLauncherJar(installDir);
		File configDir   = findJdtlsConfigDir(installDir);

		if (javaExe == null) {
			log(consolePanel, "java", "Keine kompatible JVM (Java 17–" + JDTLS_MAX_JAVA_VERSION
				+ ") gefunden. Installiere Java 21: sudo apt install openjdk-21-jdk");
			return null;
		}

		List<String> command = new ArrayList<>();

		if (launcherJar != null && configDir != null) {
			// Direktaufruf: java -jar launcher.jar -configuration configDir -data dataDir
			log(consolePanel, "java", "Starte JDT LS direkt via Launcher-JAR mit JVM "
				+ javaVersionOf(javaExe) + ": " + javaExe.getAbsolutePath());
			command.add(javaExe.getAbsolutePath());
			command.add("-Declipse.application=org.eclipse.jdt.ls.core.id1");
			command.add("-Dosgi.bundles.defaultStartLevel=4");
			command.add("-Declipse.product=org.eclipse.jdt.ls.core.product");
			command.add("-Dlog.level=ALL");
			command.add("-Xmx1G");
			command.add("--add-modules=ALL-SYSTEM");
			command.add("--add-modules");
			command.add("jdk.incubator.vector");
			command.add("--add-opens"); command.add("java.base/java.lang.reflect=ALL-UNNAMED");
			command.add("--add-opens"); command.add("java.base/java.net=ALL-UNNAMED");
			command.add("--add-opens"); command.add("java.base/java.io=ALL-UNNAMED");
			command.add("--add-opens"); command.add("java.base/java.util=ALL-UNNAMED");
			command.add("--add-opens"); command.add("java.base/java.lang=ALL-UNNAMED");
			command.add("-jar");
			command.add(launcherJar.getAbsolutePath());
			command.add("-configuration");
			command.add(configDir.getAbsolutePath());
			command.add("-data");
			command.add(dataDir.getAbsolutePath());
		} else {
			// Fallback: Wrapper-Skript mit expliziter JVM (funktioniert wenn
			// der Versionscheck des Skripts die gewählte JVM akzeptiert)
			log(consolePanel, "java", "Launcher-JAR nicht gefunden, versuche Wrapper-Skript mit JVM "
				+ javaVersionOf(javaExe) + ": " + javaExe.getAbsolutePath());
			command.add(launcher.getAbsolutePath());
			command.add("--java-executable");
			command.add(javaExe.getAbsolutePath());
			command.add("-data");
			command.add(dataDir.getAbsolutePath());
		}

		return command;
	}

	/** JDT LS unterstützt Java 17 bis zu dieser Version (inklusiv). */
	private static final int JDTLS_MAX_JAVA_VERSION = 23;

	/**
	* Sucht die beste java-Binary für JDT LS: Version im Bereich
	* [JDTLS_MIN_JAVA_VERSION, JDTLS_MAX_JAVA_VERSION], bevorzugt höchste.
	*
	* Suchreihenfolge:
	*  1. /usr/lib/jvm/* (Debian/Ubuntu/Fedora – enthält alle installierten JVMs)
	*  2. /usr/java/* (Red Hat / Amazon Linux)
	*  3. /Library/Java/JavaVirtualMachines/*\/Contents/Home  (macOS)
	*  4. C:\Program Files\Java\* und C:\Program Files\Eclipse Adoptium\* (Windows)
	*  5. JAVA_HOME Umgebungsvariable
	*  6. java.home der laufenden JVM (letzter Ausweg, auch wenn zu neu)
	*/
	private static File findCompatibleJvm(ConsolePanel consolePanel) {
		String exe = isWindows() ? "java.exe" : "java";

		List<File> searchRoots = new ArrayList<>();
		// Linux
		searchRoots.add(new File("/usr/lib/jvm"));
		searchRoots.add(new File("/usr/java"));
		// macOS
		searchRoots.add(new File("/Library/Java/JavaVirtualMachines"));
		// Windows
		searchRoots.add(new File("C:\\Program Files\\Java"));
		searchRoots.add(new File("C:\\Program Files\\Eclipse Adoptium"));
		searchRoots.add(new File("C:\\Program Files\\Microsoft"));

		// Alle Kandidaten sammeln: Pfad → Version
		List<File> candidates = new ArrayList<>();
		for (File root : searchRoots) {
			if (!root.isDirectory()) continue;
			File[] children = root.listFiles();
			if (children == null) continue;
			for (File child : children) {
				// macOS: .../JavaVirtualMachines/temurin-21.jdk/Contents/Home/bin/java
				File macHome = new File(child, "Contents/Home/bin/" + exe);
				if (macHome.isFile()) { candidates.add(macHome); continue; }
				// Linux/Windows: .../java-21-openjdk-amd64/bin/java
				File linHome = new File(child, "bin/" + exe);
				if (linHome.isFile()) { candidates.add(linHome); continue; }
				// Some distros nest one level deeper
				File[] grandchildren = child.listFiles();
				if (grandchildren != null) {
					for (File gc : grandchildren) {
						File deep = new File(gc, "bin/" + exe);
						if (deep.isFile()) candidates.add(deep);
					}
				}
			}
		}

		// JAVA_HOME und java.home als weitere Quellen
		String envJavaHome = System.getenv("JAVA_HOME");
		if (envJavaHome != null) candidates.add(new File(envJavaHome, "bin/" + exe));
		String propJavaHome = System.getProperty("java.home");
		if (propJavaHome != null) candidates.add(new File(propJavaHome, "bin/" + exe));

		// Besten Kandidaten wählen: höchste Version ≤ JDTLS_MAX_JAVA_VERSION
		File bestExe     = null;
		int  bestVersion = 0;
		File fallbackExe = null; // letzter Ausweg: irgendeine ≥ MIN-Version
		int  fallbackVer = 0;

		for (File candidate : candidates) {
			if (!candidate.isFile() || !candidate.canExecute()) continue;
			int v = javaVersionOf(candidate);
			if (v < JDTLS_MIN_JAVA_VERSION) continue;
			if (v <= JDTLS_MAX_JAVA_VERSION) {
				if (v > bestVersion) { bestVersion = v; bestExe = candidate; }
			} else {
				if (v > fallbackVer) { fallbackVer = v; fallbackExe = candidate; }
			}
		}

		if (bestExe != null) {
			log(consolePanel, "java", "Starte JDT LS mit JVM " + bestVersion + ": " + bestExe.getAbsolutePath());
			return bestExe;
		}
		// Kein kompatibler Kandidat – letzter Ausweg mit zu neuer JVM.
		// JDT LS könnte trotzdem laufen, wenn die Version nur knapp darüber liegt.
		if (fallbackExe != null) {
			log(consolePanel, "java",
				"Warnung: Keine JVM im Bereich " + JDTLS_MIN_JAVA_VERSION + "–" + JDTLS_MAX_JAVA_VERSION
				+ " gefunden. Versuche es mit Java " + fallbackVer + " (" + fallbackExe.getAbsolutePath()
				+ ") – JDT LS könnte mit dieser Version nicht kompatibel sein. "
				+ "Installiere Java 21 für zuverlässigen Betrieb.");
			return fallbackExe;
		}
		log(consolePanel, "java",
			"Keine geeignete JVM (Java " + JDTLS_MIN_JAVA_VERSION + "–" + JDTLS_MAX_JAVA_VERSION
			+ ") gefunden. Installiere Java 21 (z. B. 'sudo apt install openjdk-21-jdk').");
		return null;
	}

	/**
	* Fragt die Hauptversionsnummer einer java-Binary ab, indem sie kurz
	* mit "-XshowSettings:property -version" aufgerufen wird.
	* Gibt 0 zurück, wenn die Version nicht ermittelt werden kann.
	*/
	private static int javaVersionOf(File javaExe) {
		try {
			ProcessBuilder pb = new ProcessBuilder(
				javaExe.getAbsolutePath(), "-XshowSettings:property", "-version");
			pb.redirectErrorStream(true);
			Process p = pb.start();
			String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			p.waitFor(5, TimeUnit.SECONDS);
			// "java.version = 21.0.3"  or  "java.version = 25-ea"
			for (String line : output.split("\n")) {
				if (line.contains("java.version")) {
					String val = line.substring(line.indexOf('=') + 1).trim();
					// Strip pre-release suffix: "25-ea" → "25", "21.0.3" → "21"
					val = val.split("[.\\-]")[0];
					return Integer.parseInt(val);
				}
			}
		} catch (Exception ignored) {}
		return 0;
	}

	/**
	* Liest die Hauptversionsnummer der laufenden JVM aus
	* (z. B. 21 für Java 21, 11 für Java 11).
	*/
	private static int currentJavaMajorVersion() {
		// Runtime.version() ist seit Java 9 verfügbar.
		try {
			return Runtime.version().feature();
		} catch (Exception ex) {
			// Fallback: "java.version" = "1.8.0_xx" (Java 8) oder "11.0.x" (Java 9+)
			String v = System.getProperty("java.version", "0");
			if (v.startsWith("1.")) v = v.substring(2); // "1.8..." → "8..."
			int dot = v.indexOf('.');
			String major = dot > 0 ? v.substring(0, dot) : v;
			try { return Integer.parseInt(major); } catch (NumberFormatException nfe) { return 0; }
		}
	}

	private static File findJdtlsLauncher(File installDir) {
		File script = new File(installDir, "bin" + File.separator + (isWindows() ? "jdtls.bat" : "jdtls"));
		return script.isFile() ? script : null;
	}

	/**
	* Sucht den JDT-LS-Launcher-JAR in installDir.
	* Das JAR liegt unter plugins/ und heißt
	* "org.eclipse.equinox.launcher_<version>.jar".
	*/
	private static File findJdtlsLauncherJar(File installDir) {
		File plugins = new File(installDir, "plugins");
		if (!plugins.isDirectory()) return null;
		File[] jars = plugins.listFiles(f ->
			f.getName().startsWith("org.eclipse.equinox.launcher_") && f.getName().endsWith(".jar"));
		if (jars == null || jars.length == 0) return null;
		// Bei mehreren Versionen die neueste nehmen (lexikografisch größte)
		File best = null;
		for (File jar : jars) {
			if (best == null || jar.getName().compareTo(best.getName()) > 0) best = jar;
		}
		return best;
	}

	/**
	* Sucht das passende OSGi-Konfigurations-Verzeichnis für den Launcher.
	* Liegt unter "config_linux", "config_mac" oder "config_win".
	*/
	private static File findJdtlsConfigDir(File installDir) {
		String os = System.getProperty("os.name", "").toLowerCase();
		String suffix;
		if (os.contains("win"))   suffix = "config_win";
		else if (os.contains("mac")) suffix = "config_mac";
		else                         suffix = "config_linux";
		File dir = new File(installDir, suffix);
		return dir.isDirectory() ? dir : null;
	}

	private static boolean downloadAndExtractJdtls(File installDir, ConsolePanel consolePanel) {
		try {
			installDir.mkdirs();
			log(consolePanel, "java", "Lade Java-Language-Server (Eclipse JDT LS) herunter – das passiert nur beim allerersten Mal und kann je nach Verbindung einige Minuten dauern …");

			HttpClient client = HttpClient.newBuilder()
			.followRedirects(HttpClient.Redirect.NORMAL)
			.connectTimeout(Duration.ofSeconds(15))
			.build();
			HttpRequest request = HttpRequest.newBuilder(URI.create(JDTLS_DOWNLOAD_URL))
			.timeout(Duration.ofMinutes(15))
			.GET()
			.build();
			HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
			if (response.statusCode() != 200) {
				log(consolePanel, "java", "Download fehlgeschlagen (HTTP " + response.statusCode() + ").");
				deleteDir(installDir); // beschädigtes/leeres Verzeichnis entfernen, damit nächster Versuch sauber startet
				return false;
			}
			try (InputStream in = response.body()) {
				TarExtractor.extractTarGz(in, installDir);
			}
			log(consolePanel, "java", "Java-Language-Server erfolgreich installiert unter " + installDir);
			return true;
		} catch (Exception ex) {
			log(consolePanel, "java", "Download/Installation fehlgeschlagen: " + ex.getMessage() + " - falle auf Wortvervollständigung zurück.");
			deleteDir(installDir); // beim nächsten Versuch neu herunterladen statt halb-entpacktes Archiv zu verwenden
			return false;
		}
	}

	/** Löscht ein Verzeichnis rekursiv (best-effort, kein Fehler bei Fehlschlag). */
	private static void deleteDir(File dir) {
		if (dir == null || !dir.exists()) return;
		File[] children = dir.listFiles();
		if (children != null) {
			for (File child : children) deleteDir(child);
		}
		dir.delete();
	}

	// ── Gemeinsame Hilfsfunktionen ───────────────────────────────────────

	private static boolean isWindows() {
		return System.getProperty("os.name", "").toLowerCase().contains("win");
	}

	private static String findExecutable(String... candidates) {
		for (String candidate : candidates) {
			if (runProcessSilent(List.of(candidate, "--version"))) return candidate;
		}
		return null;
	}

	private static boolean runProcessSilent(List<String> command) {
		try {
			ProcessBuilder pb = new ProcessBuilder(command);
			pb.redirectErrorStream(true);
			Process p = pb.start();
			p.getInputStream().readAllBytes();
			return p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0;
		} catch (Exception ex) {
			return false;
		}
	}

	private static boolean runProcess(ConsolePanel consolePanel, String languageId, List<String> command) {
		try {
			ProcessBuilder pb = new ProcessBuilder(command);
			pb.redirectErrorStream(true);
			Process p = pb.start();
			try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
				String line;
				while ((line = r.readLine()) != null) {
					log(consolePanel, languageId, line);
				}
			}
			return p.waitFor(10, TimeUnit.MINUTES) && p.exitValue() == 0;
		} catch (Exception ex) {
			return false;
		}
	}

	private static void log(ConsolePanel consolePanel, String languageId, String msg) {
		if (consolePanel != null) consolePanel.log("[LSP:" + languageId + "] " + msg + "\n", Color.CYAN);
	}
}