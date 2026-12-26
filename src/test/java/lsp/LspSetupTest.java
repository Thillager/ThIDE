package lsp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Projektsuche, JDK-Erkennung und Konsolenfilter. */
class LspSetupTest {

    @TempDir
    Path temp;

    @ParameterizedTest
    @ValueSource(strings = {"pom.xml", "build.gradle", ".git", ".project"})
    void projectRootIsFoundByMarker(String marker) throws IOException {
        Files.createFile(temp.resolve(marker));
        File pkg = Files.createDirectories(temp.resolve("a/b")).toFile();
        assertEquals(temp.toFile(), LspManager.findProjectRoot(pkg));
    }

    @Test
    void parentOfSrcIsProjectRoot() throws IOException {
        File pkg = Files.createDirectories(temp.resolve("src/main/java/a")).toFile();
        assertEquals(temp.toFile(), LspManager.findProjectRoot(pkg));
    }

    @Test
    void missingDirectoryGivesNoRoot() {
        assertNull(LspManager.findProjectRoot(null));
    }

    @Test
    void unknownLanguageHasNoClient() {
        assertNull(LspManager.getInstance().getIfRunning("cobol"));
    }

    @Test
    void versionOfRunningJdkIsDetected() throws Exception {
        String exe = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        File java = new File(System.getProperty("java.home"), "bin/" + exe);
        assertEquals(Runtime.version().feature(), call(LspProvisioner.class, "javaVersionOf", File.class, java));
    }

    @Test
    void onlyKnownStartupNoiseIsHidden() throws Exception {
        assertEquals(true, call(LspClient.class, "isStartupNoise", String.class,
                "WARNING: Using incubator modules: jdk.incubator.vector"));
        assertEquals(false, call(LspClient.class, "isStartupNoise", String.class,
                "java.lang.NullPointerException"));
    }

    private static Object call(Class<?> owner, String name, Class<?> type, Object arg) throws Exception {
        Method method = owner.getDeclaredMethod(name, type);
        method.setAccessible(true);
        return method.invoke(null, arg);
    }
}