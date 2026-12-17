package com.srimannarayana.rag.rag;

import com.srimannarayana.rag.exception.PayloadTooLargeException;

import java.io.IOException;
import java.io.Writer;
import java.nio.file.Path;
import java.util.Objects;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

/** Extracts a PDF one page at a time and bounds accumulated UTF-8 output. */
@Component
public class BoundedPdfTextExtractor {

    public String extract(byte[] pdfBytes, int maximumPages, long maximumUtf8Bytes)
            throws IOException {
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            return extract(document, maximumPages, maximumUtf8Bytes);
        }
    }

    public String extract(Path pdfPath, int maximumPages, long maximumUtf8Bytes)
            throws IOException {
        try (PDDocument document = Loader.loadPDF(pdfPath.toFile())) {
            return extract(document, maximumPages, maximumUtf8Bytes);
        }
    }

    private String extract(
            PDDocument document,
            int maximumPages,
            long maximumUtf8Bytes
    ) throws IOException {
        try {
            int pageCount = document.getNumberOfPages();
            if (pageCount > maximumPages) {
                throw new PayloadTooLargeException(
                        "PDF exceeds the maximum of " + maximumPages + " pages"
                );
            }
            BoundedUtf8Writer output = new BoundedUtf8Writer(maximumUtf8Bytes);
            for (int page = 1; page <= pageCount; page++) {
                if (page > 1) {
                    output.write('\n');
                }
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                stripper.writeText(document, output);
            }
            output.finish();
            return output.toString();
        } catch (BoundedUtf8Writer.LimitExceededException exception) {
            throw new PayloadTooLargeException(
                    "PDF extracted text exceeds the configured byte limit"
            );
        }
    }

    private static final class BoundedUtf8Writer extends Writer {
        private final long maximumBytes;
        private final StringBuilder value = new StringBuilder();
        private long utf8Bytes;
        private boolean pendingHighSurrogate;

        private BoundedUtf8Writer(long maximumBytes) {
            this.maximumBytes = maximumBytes;
        }

        @Override
        public void write(char[] chars, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, chars.length);
            for (int index = offset; index < offset + length; index++) {
                write(chars[index]);
            }
        }

        @Override
        public void write(int character) throws IOException {
            char current = (char) character;
            if (pendingHighSurrogate) {
                if (Character.isLowSurrogate(current)) {
                    addBytes(4);
                    value.append(current);
                    pendingHighSurrogate = false;
                    return;
                }
                addBytes(1); // UTF-8 encoder replacement for an unpaired surrogate.
                pendingHighSurrogate = false;
            }

            value.append(current);
            if (Character.isHighSurrogate(current)) {
                pendingHighSurrogate = true;
            } else if (Character.isLowSurrogate(current)) {
                addBytes(1);
            } else if (current <= 0x7f) {
                addBytes(1);
            } else if (current <= 0x7ff) {
                addBytes(2);
            } else {
                addBytes(3);
            }
        }

        @Override
        public void write(String text, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, text.length());
            for (int index = offset; index < offset + length; index++) {
                write(text.charAt(index));
            }
        }

        private void addBytes(long count) throws IOException {
            if (utf8Bytes > maximumBytes - count) {
                throw new LimitExceededException();
            }
            utf8Bytes += count;
        }

        private void finish() throws IOException {
            if (pendingHighSurrogate) {
                addBytes(1);
                pendingHighSurrogate = false;
            }
        }

        @Override
        public String toString() {
            return value.toString();
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}

        private static final class LimitExceededException extends IOException {}
    }
}
