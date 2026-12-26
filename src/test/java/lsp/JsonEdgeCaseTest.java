package lsp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JsonEdgeCaseTest {

    @Test
    void specialCharactersSurviveRoundTrip() {
        String text = "\"Zitat\" \\ Pfad\r\n\tTab \u0001 äöü € 😀";
        assertEquals(text, Json.parse(Json.write(text)));
    }

    @Test
    void integersAreWrittenWithoutDecimals() {
        assertEquals("[1,-2,1.5,true,null]",
                Json.write(java.util.Arrays.asList(1.0, -2.0, 1.5, true, null)));
    }

    @Test
    void nestedStructuresAreParsed() {
        assertEquals(Map.of("a", List.of(Map.of(), List.of(), 1000.0)),
                Json.parse(" { \"a\" : [ {}, [], 1e3 ] } "));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "[1,", "{\"a\" 1}", "tru"})
    void brokenInputThrows(String input) {
        assertThrows(RuntimeException.class, () -> Json.parse(input));
    }
}