package ai;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Welcher einfache Klassenname liegt in welchem Paket? */
class TypeIndex {

	/** Übliche Wahl bei Namen, die es im JDK mehrfach gibt. */
	private static final Map<String, String> PREFERRED = new HashMap<>();
	static {
		prefer("java.util", "List", "ArrayList", "LinkedList", "Map", "HashMap", "TreeMap", "LinkedHashMap",
			"Set", "HashSet", "TreeSet", "Queue", "Deque", "ArrayDeque", "Iterator", "Collections", "Arrays",
			"Scanner", "Random", "Optional", "Objects", "Date", "Timer", "UUID", "Locale", "Comparator");
		prefer("java.util.function", "Function", "Consumer", "Supplier", "Predicate", "BiFunction");
		prefer("java.util.stream", "Collectors", "Stream", "IntStream");
		prefer("java.io", "File", "IOException", "BufferedReader", "FileReader", "FileWriter",
			"BufferedWriter", "PrintWriter", "InputStream", "OutputStream", "InputStreamReader");
		prefer("java.nio.file", "Files", "Path", "Paths");
		prefer("java.awt", "Color", "Font", "Graphics", "Graphics2D", "Dimension", "BorderLayout",
			"FlowLayout", "GridLayout");
		prefer("java.awt.event", "ActionEvent", "ActionListener", "KeyEvent", "MouseEvent");
		prefer("javax.swing", "JFrame", "JPanel", "JButton", "JLabel", "JTextField", "JTextArea",
			"JOptionPane", "SwingUtilities", "JScrollPane", "JList", "JTable");
		prefer("java.time", "LocalDate", "LocalDateTime", "LocalTime", "Duration", "Instant");
	}

	private static void prefer(String pkg, String... names) {
		for (String n : names) PREFERRED.put(n, pkg);
	}

	private static final Map<String, TypeIndex> CACHE = new HashMap<>();
	private static final long MAX_AGE_MS = 30_000;
	private static final int MAX_SOURCES = 5000;

	private static final CompletableFuture<Map<String, Set<String>>> JDK =
		new CompletableFuture<>();
	private static boolean jdkStarted;

	private final File root;
	private CompletableFuture<Map<String, Set<String>>[]> project;
	private long scannedAt;

	private TypeIndex(File root) { this.root = root; }

	static synchronized TypeIndex forProjectOf(File file) {
		File root = lsp.LspManager.findProjectRoot(file.getAbsoluteFile().getParentFile());
		TypeIndex index = CACHE.computeIfAbsent(root.getPath(), k -> new TypeIndex(root));
		startJdkScan();
		index.refresh();
		return index;
	}

	private static synchronized void startJdkScan() {
		if (jdkStarted) return;
		jdkStarted = true;
		CompletableFuture.runAsync(() -> JDK.complete(scanJdk()));
	}

	private synchronized CompletableFuture<Map<String, Set<String>>[]> refresh() {
		if (project == null || project.isDone() && System.currentTimeMillis() - scannedAt > MAX_AGE_MS) {
			scannedAt = System.currentTimeMillis();
			project = CompletableFuture.supplyAsync(() -> scanProject(root));
		}
		return project;
	}

	/** Gibt es pkg.name? */
	boolean contains(String pkg, String name) {
		Map<String, Set<String>>[] own = refresh().join();
		return has(own[0], name, pkg) || has(own[1], name, pkg) || has(JDK.join(), name, pkg);
	}

	private static boolean has(Map<String, Set<String>> map, String name, String pkg) {
		return map.getOrDefault(name, Set.of()).contains(pkg);
	}

	/**
	 * Das Paket, aus dem name importiert werden sollte, oder null bei
	 * unbekannten bzw. mehrdeutigen Namen. Eigene Klassen haben Vorrang.
	 */
	String packageOf(String name, String ownPackage) {
		Map<String, Set<String>>[] own = refresh().join();
		Set<String> sources = own[0].get(name);
		if (sources != null) {
			if (sources.contains(ownPackage)) return ownPackage;
			return single(sources);
		}
		Map<String, Set<String>> jdk = JDK.join();
		if (jdk.containsKey(name) && jdk.get(name).contains("java.lang")) return "java.lang";
		if (PREFERRED.containsKey(name)) return PREFERRED.get(name);
		Set<String> libraries = own[1].getOrDefault(name, Set.of());
		Set<String> all = new HashSet<>(jdk.getOrDefault(name, Set.of()));
		all.addAll(libraries);
		return single(all);
	}

	private static String single(Set<String> set) {
		return set.size() == 1 ? set.iterator().next() : null;
	}

	private static void add(Map<String, Set<String>> map, String name, String pkg) {
		map.computeIfAbsent(name, k -> new HashSet<>()).add(pkg);
	}

	/** Öffentliche Java-APIs aus der laufenden Laufzeitumgebung. */
	private static Map<String, Set<String>> scanJdk() {
		Map<String, Set<String>> result = new HashMap<>();
		try {
			Path modules = FileSystems.getFileSystem(URI.create("jrt:/")).getPath("modules");
			try (var list = Files.list(modules)) {
				for (Path module : list.toList()) {
					for (String top : List.of("java", "javax")) {
						Path start = module.resolve(top);
						if (!Files.isDirectory(start)) continue;
						try (var walk = Files.walk(start)) {
							walk.forEach(p -> addClassEntry(result, module.relativize(p).toString()));
						}
					}
				}
			}
		} catch (IOException | RuntimeException e) {
			// ohne Index werden nur die bevorzugten Namen importiert
		}
		return result;
	}

	private static void addClassEntry(Map<String, Set<String>> map, String entry) {
		int slash = entry.lastIndexOf('/');
		if (slash < 0 || !entry.endsWith(".class") || entry.indexOf('$') >= 0) return;
		add(map, entry.substring(slash + 1, entry.length() - 6), entry.substring(0, slash).replace('/', '.'));
	}

	/** [0] = Klassen aus den Projektquellen, [1] = Klassen aus Jars in lib/ und libs/. */
	@SuppressWarnings("unchecked")
	private static Map<String, Set<String>>[] scanProject(File root) {
		Map<String, Set<String>> sources = new HashMap<>();
		Map<String, Set<String>> libraries = new HashMap<>();
		Pattern pkg = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;");
		try {
			Files.walkFileTree(root.toPath(), new SimpleFileVisitor<Path>() {
				private int count;

				@Override
				public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
					String n = dir.getFileName() == null ? "" : dir.getFileName().toString();
					boolean skip = n.startsWith(".") || n.equals("out") || n.equals("build")
						|| n.equals("target") || n.equals("node_modules");
					return skip && !dir.equals(root.toPath()) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFile(Path f, BasicFileAttributes attrs) throws IOException {
					String n = f.getFileName().toString();
					if (!n.endsWith(".java") || attrs.size() > 1_000_000) return FileVisitResult.CONTINUE;
					Matcher m = pkg.matcher(new String(Files.readAllBytes(f), StandardCharsets.UTF_8));
					add(sources, n.substring(0, n.length() - 5), m.find() ? m.group(1) : "");
					return ++count < MAX_SOURCES ? FileVisitResult.CONTINUE : FileVisitResult.TERMINATE;
				}

				@Override
				public FileVisitResult visitFileFailed(Path f, IOException e) {
					return FileVisitResult.CONTINUE;
				}
			});
		} catch (IOException e) {
			// Teilergebnis reicht
		}
		for (String dir : new String[] {"lib", "libs"}) {
			File[] jars = new File(root, dir).listFiles((d, n) -> n.endsWith(".jar"));
			if (jars == null) continue;
			for (File jar : jars) {
				try (JarFile j = new JarFile(jar)) {
					j.stream().map(JarEntry::getName)
						.filter(n -> !n.startsWith("META-INF/"))
						.forEach(n -> addClassEntry(libraries, n));
				} catch (IOException e) {
					// kaputtes Jar überspringen
				}
			}
		}
		return new Map[] {sources, libraries};
	}
}
