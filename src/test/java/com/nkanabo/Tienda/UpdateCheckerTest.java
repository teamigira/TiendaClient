package com.nkanabo.Tienda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class UpdateCheckerTest {

    private static final String SHA = "c99e63fda8004bed92f7687003debe13101c829627747549e37156cf5bf1d441";

    @Test
    void ignoresUnsignedManifest() {
        assertNull(UpdateChecker.parse("{\"version\":\"99.0.0\",\"url\":\"https://example.com/a.msi\","
                + "\"sha256\":\"" + SHA + "\"}"));
    }

    @Test
    void ignoresForgedSignature() {
        assertNull(UpdateChecker.parse("{\"version\":\"99.0.0\",\"url\":\"https://example.com/a.msi\","
                + "\"sha256\":\"" + SHA + "\",\"signature\":\"AAAA\"}"));
    }

    @Test
    void ignoresPlainHttpAndMissingHash() {
        assertNull(UpdateChecker.parse("{\"version\":\"99.0.0\",\"url\":\"http://example.com/a.msi\","
                + "\"sha256\":\"" + SHA + "\",\"signature\":\"AAAA\"}"));
        assertNull(UpdateChecker.parse("{\"version\":\"99.0.0\",\"url\":\"https://example.com/a.msi\"}"));
    }

    @Test
    void signedTextMatchesReleaseTool() {
        assertEquals("TIENDA-UPDATE|2.2.0|https://x/y.msi|" + SHA,
                UpdateChecker.signedText("2.2.0", "https://x/y.msi", SHA.toUpperCase()));
    }
}
