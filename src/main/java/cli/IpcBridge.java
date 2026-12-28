package cli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import javax.swing.SwingUtilities;

public class IpcBridge {
	private static final int PORT = 47119;

	/**
	 * Versucht, einen Befehl an eine bereits laufende Instanz zu senden.
	 * @return true, wenn eine laufende Instanz erreicht wurde (dieser Prozess kann sich dann beenden).
	 */
	public static boolean sendToRunningInstance(String command) {
		try (Socket socket = new Socket(InetAddress.getByName("127.0.0.1"), PORT);
			 PrintWriter out = new PrintWriter(socket.getOutputStream(), true)) {
			out.println(command);
			return true;
		} catch (ConnectException e) {
			// Keine laufende Instanz gefunden
			return false;
		} catch (IOException e) {
			return false;
		}
	}

	/**
	 * Startet den Listener in der Hauptinstanz.
	 */
	public static void startServer() {
		Thread listener = new Thread(() -> {
			try (ServerSocket serverSocket = new ServerSocket(PORT, 10, InetAddress.getByName("127.0.0.1"))) {
				while (!serverSocket.isClosed()) {
					try (Socket client = serverSocket.accept();
						 BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream()))) {
						String line = in.readLine();
						if ("REFRESH".equals(line)) {
							SwingUtilities.invokeLater(SmallParameters::refreshFileTree);
						}
					} catch (IOException ignored) {
					}
				}
			} catch (IOException e) {
				System.err.println("[IPC] Konnte Port " + PORT + " nicht binden: " + e.getMessage());
			}
		}, "ThIDE-IPC-Listener");

		listener.setDaemon(true);
		listener.start();
	}
}