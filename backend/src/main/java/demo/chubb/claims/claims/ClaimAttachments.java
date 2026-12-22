package demo.chubb.claims.claims;

import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class ClaimAttachments {
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    private ClaimAttachments() {}

    static ClaimRepository.Attachment read(MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Attachment is empty");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Attachment exceeds 2 MiB");
        }
        String name = file.getOriginalFilename();
        if (!safeBasename(name)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a simple attachment filename without a path");
        }
        String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String expectedType = switch (extension) {
            case "pdf" -> "application/pdf";
            case "txt" -> "text/plain";
            default -> throw unsupported();
        };
        String supplied = file.getContentType();
        if (supplied != null) {
            String baseType = supplied.split(";", 2)[0].strip();
            if (!baseType.equalsIgnoreCase(expectedType) && !baseType.equalsIgnoreCase("application/octet-stream")) {
                throw unsupported();
            }
        }
        byte[] content = file.getBytes();
        if (extension.equals("pdf") ? !hasPdfHeader(content) : !isUtf8Text(content)) {
            throw unsupported();
        }
        return new ClaimRepository.Attachment(name, content);
    }

    static String downloadName(String storedName) {
        return safeBasename(storedName) ? storedName : "attachment";
    }

    private static boolean safeBasename(String name) {
        return name != null && name.matches("[A-Za-z0-9][A-Za-z0-9 ._-]{0,114}\\.[A-Za-z0-9]{1,4}")
                && !name.contains("..")
                && !name.matches("(?i)(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])\\..*");
    }

    private static boolean hasPdfHeader(byte[] content) {
        return content.length >= 9 && new String(content, 0, 9, StandardCharsets.US_ASCII)
                .matches("%PDF-[0-9]\\.[0-9][\\r\\n]");
    }

    private static boolean isUtf8Text(byte[] content) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content)).chars()
                    .noneMatch(c -> Character.isISOControl(c) && c != '\t' && c != '\r' && c != '\n');
        } catch (CharacterCodingException invalid) {
            return false;
        }
    }

    private static ResponseStatusException unsupported() {
        return new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "Attachment must be a PDF or UTF-8 text file with matching content");
    }
}
