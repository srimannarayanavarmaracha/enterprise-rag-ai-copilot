
package com.srimannarayana.rag.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.srimannarayana.rag.rag.AdminDocumentService;
import com.srimannarayana.rag.repository.KnowledgeDocumentRepository;
import com.srimannarayana.rag.repository.UserAccountRepository;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.Socket;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class MultipartUploadBoundaryIntegrationTest {

    private static final int MAX_FILE_BYTES = 15 * 1024 * 1024;
    private static final int MAX_REQUEST_BYTES = 16 * 1024 * 1024;
    private static final String BOUNDARY = "RagBoundary42";

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserAccountRepository userRepository;

    @Autowired
    private com.srimannarayana.rag.repository.RefreshTokenSessionRepository refreshTokenSessionRepository;

    @Autowired
    private KnowledgeDocumentRepository documentRepository;

    @Autowired
    private AdminDocumentService adminDocumentService;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    void enforcesRealMultipartFileAndRequestBoundaries() throws Exception {

        String email = "multipart-boundary-" + UUID.randomUUID()
                + "@example.test";
        String token = register(email);
        String acceptedTitle = "boundary-" + UUID.randomUUID() + ".pdf";

        try {
            // Exact file and request boundaries must be accepted.
            byte[] exactFile = paddedPdf(MAX_FILE_BYTES);
            byte[] exactRequest = multipartBody(
                    acceptedTitle, exactFile, MAX_REQUEST_BYTES);

            assertEquals(MAX_REQUEST_BYTES, exactRequest.length);

            HttpResponse<String> accepted = upload(token, exactRequest);
            assertEquals(201, accepted.statusCode(), accepted.body());

            JsonNode acceptedJson = objectMapper.readTree(accepted.body());
            long documentId = acceptedJson.get("id").asLong();

            assertTrue(documentRepository.existsById(documentId));

            adminDocumentService.deleteDocument(documentId);

            assertFalse(documentRepository.existsById(documentId));

            // A file exceeding the configured maximum must be rejected.
            String overFileTitle = "over-file-" + UUID.randomUUID() + ".pdf";
            byte[] overFile = paddedPdf(MAX_FILE_BYTES + 1);

            HttpResponse<String> fileRejected = upload(
                    token, multipartBody(overFileTitle, overFile, -1));

            assertProblem413(fileRejected);
            assertTitleAbsent(email, overFileTitle);

            // The actual request limit must also apply when Content-Length
            // is unknown and the request is sent using chunked transfer.
            String overRequestTitle =
                    "over-request-" + UUID.randomUUID() + ".pdf";

            byte[] smallPdf = paddedPdf(1024);
            byte[] oversizedRequest = multipartBody(
                    overRequestTitle,
                    smallPdf,
                    MAX_REQUEST_BYTES + 1
            );

            assertEquals(MAX_REQUEST_BYTES + 1, oversizedRequest.length);

            HttpResponse<String> chunkedRejected =
                    uploadChunked(token, oversizedRequest);

            assertProblem413(chunkedRejected);
            assertTitleAbsent(email, overRequestTitle);

            // A declared request size exceeding the configured maximum
            // must be rejected before the request body is uploaded.
            String oversizedRequestResponse =
                    uploadWithOversizedDeclaredLength(token);

            assertProblem413(oversizedRequestResponse);

        } finally {
            documentRepository.findAllByUploadedByOrderByCreatedAtDesc(email)
                    .forEach(document ->
                            adminDocumentService.deleteDocument(document.getId()));

            refreshTokenSessionRepository.deleteByUserAccount_Email(email);
            userRepository.findByEmail(email).ifPresent(userRepository::delete);
            userRepository.flush();
        }
    }

    private String register(String email) throws Exception {
        String payload = objectMapper.writeValueAsString(java.util.Map.of(
                "email", email,
                "password", "Password@123",
                "fullName", "Multipart Boundary Test"));

        HttpRequest request = HttpRequest.newBuilder(
                        uri("/api/v1/auth/register"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();

        HttpResponse<String> response = client.send(
                request, HttpResponse.BodyHandlers.ofString());

        assertEquals(201, response.statusCode(), response.body());

        return objectMapper.readTree(response.body())
                .get("accessToken").asText();
    }

    private HttpResponse<String> upload(String token, byte[] body)
            throws Exception {

        HttpRequest request = HttpRequest.newBuilder(
                        uri("/api/v1/documents/upload"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type",
                        "multipart/form-data; boundary=" + BOUNDARY)
                .expectContinue(true)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();

        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> uploadChunked(
            String token,
            byte[] body
    ) throws Exception {

        HttpRequest.BodyPublisher publisher =
                HttpRequest.BodyPublishers.ofInputStream(
                        () -> new ByteArrayInputStream(body)
                );

        assertEquals(-1L, publisher.contentLength());

        HttpRequest request = HttpRequest.newBuilder(
                        uri("/api/v1/documents/upload"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type",
                        "multipart/form-data; boundary=" + BOUNDARY)
                .POST(publisher)
                .build();

        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void assertProblem413(HttpResponse<String> response)
            throws Exception {

        assertEquals(413, response.statusCode(), response.body());

        assertTrue(response.headers().firstValue("Content-Type")
                .orElse("")
                .startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE));

        JsonNode body = objectMapper.readTree(response.body());

        assertEquals(413, body.get("status").asInt());
        assertEquals("Payload Too Large", body.get("title").asText());
    }

    private String uploadWithOversizedDeclaredLength(String token)
            throws Exception {

        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(10_000);

            String headers = "POST /api/v1/documents/upload HTTP/1.1\r\n"
                    + "Host: localhost\r\n"
                    + "Authorization: Bearer " + token + "\r\n"
                    + "Content-Type: multipart/form-data; boundary="
                    + BOUNDARY + "\r\n"
                    + "Content-Length: " + (MAX_REQUEST_BYTES + 1) + "\r\n"
                    + "Expect: 100-continue\r\n"
                    + "Connection: close\r\n\r\n";

            socket.getOutputStream().write(
                    headers.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();

            return new String(
                    socket.getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8);
        }
    }

    private void assertProblem413(String rawResponse) throws Exception {

        assertTrue(rawResponse.contains("HTTP/1.1 413"), rawResponse);

        assertTrue(rawResponse.toLowerCase()
                .contains(MediaType.APPLICATION_PROBLEM_JSON_VALUE));

        int bodyOffset = rawResponse.lastIndexOf("\r\n\r\n") + 4;

        assertTrue(bodyOffset >= 4, rawResponse);

        JsonNode body = objectMapper.readTree(
                rawResponse.substring(bodyOffset));

        assertEquals(413, body.get("status").asInt());
        assertEquals("Payload Too Large", body.get("title").asText());
    }

    private void assertTitleAbsent(String email, String title) {
        assertFalse(documentRepository
                .findAllByUploadedByOrderByCreatedAtDesc(email).stream()
                .anyMatch(document -> title.equals(document.getTitle())));
    }

    private byte[] multipartBody(
            String filename,
            byte[] pdf,
            int targetBytes
    ) throws Exception {

        int initialCapacity = targetBytes > 0
                ? targetBytes
                : pdf.length + 1024;

        ByteArrayOutputStream output =
                new ByteArrayOutputStream(initialCapacity);

        write(output, "--" + BOUNDARY + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\""
                + filename + "\"\r\n"
                + "Content-Type: application/pdf\r\n\r\n");

        output.write(pdf);

        write(output, "\r\n--" + BOUNDARY + "\r\n"
                + "Content-Disposition: form-data; name=\"padding\"\r\n\r\n");

        if (targetBytes > 0) {
            byte[] suffix = ("\r\n--" + BOUNDARY + "--\r\n")
                    .getBytes(StandardCharsets.US_ASCII);

            int paddingLength = targetBytes - output.size() - suffix.length;

            if (paddingLength < 0) {
                throw new IllegalArgumentException("Target body is too small");
            }

            writeRepeated(output, (byte) 'a', paddingLength);
            output.write(suffix);
        } else {
            write(output, "\r\n--" + BOUNDARY + "--\r\n");
        }

        return output.toByteArray();
    }

    private byte[] paddedPdf(int targetBytes) throws Exception {

        byte[] original;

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
                stream.showText("small boundary test PDF");
                stream.endText();
            }

            document.save(output);
            original = output.toByteArray();
        }

        byte[] eof = "%%EOF".getBytes(StandardCharsets.US_ASCII);
        int eofOffset = lastIndexOf(original, eof);

        if (eofOffset < 0 || targetBytes < original.length) {
            throw new IllegalArgumentException("Invalid PDF padding target");
        }

        ByteArrayOutputStream padded =
                new ByteArrayOutputStream(targetBytes);

        padded.write(original, 0, eofOffset);

        writeRepeated(padded, (byte) ' ', targetBytes - original.length);

        padded.write(
                original,
                eofOffset,
                original.length - eofOffset);

        return padded.toByteArray();
    }

    private int lastIndexOf(byte[] source, byte[] target) {
        outer:
        for (int index = source.length - target.length; index >= 0; index--) {
            for (int offset = 0; offset < target.length; offset++) {
                if (source[index + offset] != target[offset]) {
                    continue outer;
                }
            }
            return index;
        }

        return -1;
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private void write(ByteArrayOutputStream output, String value) {
        output.writeBytes(value.getBytes(StandardCharsets.US_ASCII));
    }

    private void writeRepeated(
            ByteArrayOutputStream output,
            byte value,
            int count
    ) {
        byte[] block = new byte[Math.min(count, 8192)];
        java.util.Arrays.fill(block, value);

        int remaining = count;

        while (remaining > 0) {
            int writeLength = Math.min(remaining, block.length);
            output.write(block, 0, writeLength);
            remaining -= writeLength;
        }
    }
}
