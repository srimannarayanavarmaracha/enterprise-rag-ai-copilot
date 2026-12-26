package com.srimannarayana.rag.rag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.srimannarayana.rag.exception.PayloadTooLargeException;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

class BoundedPdfTextExtractorTest {

    private final BoundedPdfTextExtractor extractor =
            new BoundedPdfTextExtractor();

    @Test
    void acceptsExactly500PagesAndRejects501BeforeExtraction() throws Exception {
        byte[] fiveHundredPages = pdfWithPages(500, true);
        String extractedPages = extractor.extract(fiveHundredPages, 500, 4096);
        assertTrue(extractedPages.contains("page content"),
                "Extracted PDF text was: " + extractedPages);

        assertThrows(PayloadTooLargeException.class,
                () -> extractor.extract(pdfWithPages(501, true), 500, 4096));
    }

    @Test
    void enforcesExtractedUtf8BoundaryIncludingMultibyteCharacters()
            throws Exception {
        byte[] pdf = pdfWithText("\u00E9");
        String extracted = extractor.extract(pdf, 500, 4096);
        assertTrue(extracted.contains("\u00E9"), "Extracted PDF text was: " + extracted);

        long exactBytes = extracted.getBytes(StandardCharsets.UTF_8).length;
        assertEquals(extracted, extractor.extract(pdf, 500, exactBytes));
        assertThrows(PayloadTooLargeException.class,
                () -> extractor.extract(pdf, 500, exactBytes - 1));
    }

    private byte[] pdfWithPages(int count, boolean withText) throws Exception {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            for (int index = 0; index < count; index++) {
                PDPage page = new PDPage();
                document.addPage(page);
                if (withText && index == 0) {
                    try (PDPageContentStream stream =
                                 new PDPageContentStream(document, page)) {
                        stream.beginText();
                        stream.setFont(new PDType1Font(
                                Standard14Fonts.FontName.HELVETICA), 12);
                        stream.newLineAtOffset(50, 700);
                        stream.showText("page content");
                        stream.endText();
                    }
                }
            }
            document.save(output);
            return output.toByteArray();
        }
    }

    private byte[] pdfWithText(String text) throws Exception {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream =
                         new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(
                        Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(50, 700);
                stream.showText(text);
                stream.endText();
            }
            document.save(output);
            return output.toByteArray();
        }
    }
}
