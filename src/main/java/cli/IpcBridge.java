package cli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import javax.swing.SwingUtilities;

public class IpcBridge {
	private static final Path PORT_FILE = Paths.get(
		System.getProperty("user.home"),
		".thide",
		"ipc.port"
	);

	/**
	 * Versucht, einen Befehl an eine bereits laufende Instanz zu senden.
	 * @return true, wenn eine laufende Instanz erreicht wurde (dieser Prozess kann sich dann beenden).
	 */
	public static boolean sendToRunningInstance(String command) {
		Integer port = readPortFile();
		if (port == null) {
			return false;
		}

		try (Socket socket = new Socket(InetAddress.getByName("127.0.0.1"), port);
			 PrintWriter out = new PrintWriter(socket.getOutputStream(), true)) {
			out.println(command);
			return true;
		} catch (ConnectException e) {
			// Vermutlich veraltete Port-Datei von einem abgestürzten Prozess
			return false;
		} catch (IOException e) {
			return false;
		}
	}

	/**
	 * Startet den Listener in der Hauptinstanz mit einem dynamisch zugewiesenen Port.
	 */
	public static void startServer() {
		Thread listener = new Thread(() -> {
			try (ServerSocket serverSocket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
				int port = serverSocket.getLocalPort();
				writePortFile(port);

				while (!serverSocket.isClosed()) {
					try (Socket client = serverSocket.accept();
						 BufferedReader in = new BufferedReader(
							 new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8))) {
						String line = in.readLine();
						if ("REFRESH".equals(line)) {
							SwingUtilities.invokeLater(SmallParameters::refreshFileTree);
						}
					} catch (IOException ignored) {
					}
				}
			} catch (IOException e) {
				System.err.println("[IPC] Konnte IPC-Server nicht starten: " + e.getMessage());
			} finally {
				deletePortFileQuietly();
			}
		}, "ThIDE-IPC-Listener");

		listener.setDaemon(true);
		listener.start();
	}

	private static Integer readPortFile() {
		if (!Files.isRegularFile(PORT_FILE)) {
			return null;
		}
		try {
			String content = Files.readString(PORT_FILE, StandardCharsets.UTF_8).trim();
			int port = Integer.parseInt(content);
			return (port > 0 && port <= 65535) ? port : null;
		} catch (IOException | NumberFormatException e) {
			return null;
		}
	}

	private static void writePortFile(int port) throws IOException {
		Path parent = PORT_FILE.getParent();
		if (parent != null) {
			Files.createDirectories(parent);
		}
		Files.writeString(
			PORT_FILE,
			Integer.toString(port),
			StandardCharsets.UTF_8,
			StandardOpenOption.CREATE,
			StandardOpenOption.TRUNCATE_EXISTING,
			StandardOpenOption.WRITE
		);
		PORT_FILE.toFile().deleteOnExit();
	}

	private static void deletePortFileQuietly() {
		try {
			Files.deleteIfExists(PORT_FILE);
		} catch (IOException ignored) {
		}
	}
}