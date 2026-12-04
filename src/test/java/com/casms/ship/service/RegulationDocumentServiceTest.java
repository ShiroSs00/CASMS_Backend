package com.casms.ship.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RegulationDocumentServiceTest {
    @Test
    void allowsBasicMarkdownButRejectsActiveContent() {
        assertTrue(RegulationDocumentService.safeMarkdown("# Quy định\n- Tuân thủ hướng dẫn\n- **Giữ vé**"));
        assertFalse(RegulationDocumentService.safeMarkdown("<img src=x onerror=alert(1)>"));
        assertFalse(RegulationDocumentService.safeMarkdown("[mở](javascript:alert(1))"));
        assertFalse(RegulationDocumentService.safeMarkdown("&lt;script&gt;"));
        assertFalse(RegulationDocumentService.safeMarkdown("text\u0000suffix"));
    }
}
