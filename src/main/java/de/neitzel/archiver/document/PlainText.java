package de.neitzel.archiver.document;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Bounded snapshot of the bytes verified when a TXT tab was opened. */
public final class PlainText {
    /** Common encodings in menu order, including older Mac and DOS documents. */
    public static final List<Charset> ENCODINGS = List.of("UTF-8", "windows-1252", "ISO-8859-1",
            "ISO-8859-15", "UTF-16LE", "UTF-16BE", "UTF-32LE", "UTF-32BE", "x-MacRoman",
            "IBM850", "IBM437", "windows-1250", "ISO-8859-2", "windows-1251", "KOI8-R",
            "windows-1253", "windows-1254", "windows-1255", "windows-1256", "Shift_JIS",
            "GB18030", "Big5", "EUC-KR").stream().filter(Charset::isSupported).map(Charset::forName).toList();

    /** One rendering of the snapshot.
     * @param preview escaped content and decoded text
     * @param charset effective character set
     * @param replacements whether unreadable bytes or control characters were replaced
     */
    public record Decoded(TextPreview preview, Charset charset, boolean replacements) {}

    /** Original input, including a possible extra byte indicating truncation. */
    private final byte[] bytes;

    /** Reads the preview once so a later encoding change cannot display different file contents.
     * @param file verified input
     * @throws IOException on an inaccessible file
     */
    public PlainText(Path file) throws IOException {
        try (var stream = Files.newInputStream(file)) {
            bytes = stream.readNBytes(TextPreview.LIMIT + 1);
        }
    }

    /** Indicates an incomplete preview.
     * @return whether the source exceeds the preview limit
     */
    public boolean truncated() { return bytes.length > TextPreview.LIMIT; }

    /** Honors an explicit choice even when it conflicts with automatic detection.
     * @param requested selected charset or null for automatic decoding
     * @return preview for this choice
     */
    public Decoded decode(Charset requested) {
        Charset charset = requested == null ? unicodeEncoding() : requested;
        if (charset == null) {
            var utf8 = decodeBytes(StandardCharsets.UTF_8, CodingErrorAction.REPORT);
            if (utf8 != null) return render(utf8, StandardCharsets.UTF_8, false);
            charset = Charset.forName("windows-1252");
        }
        String text = decodeBytes(charset, CodingErrorAction.REPORT);
        boolean damaged = text == null;
        if (damaged) text = decodeBytes(charset, CodingErrorAction.REPLACE);
        return render(text, charset, damaged);
    }

    /** Decodes a prefix without treating a character split by the preview limit as malformed.
     * @param charset encoding to use
     * @param errors treatment of undecodable bytes
     * @return decoded characters, or null if strict decoding failed
     */
    private String decodeBytes(Charset charset, CodingErrorAction errors) {
        var input = ByteBuffer.wrap(bytes, 0, Math.min(bytes.length, TextPreview.LIMIT));
        var decoder = charset.newDecoder().onMalformedInput(errors).onUnmappableCharacter(errors);
        var output = CharBuffer.allocate((int) Math.ceil(input.remaining() * (double) decoder.maxCharsPerByte()));
        var result = decoder.decode(input, output, !truncated());
        if (result.isError()) return null;
        if (!truncated()) decoder.flush(output);
        return output.flip().toString();
    }

    /** Removes a leading marker and makes unexpected control characters visible.
     * @param text decoded input
     * @param charset effective encoding
     * @param damaged whether any bytes were replaced
     * @return safe literal preview
     */
    private static Decoded render(String text, Charset charset, boolean damaged) {
        if (text.startsWith("\ufeff")) text = text.substring(1);
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder cleaned = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isISOControl(c) && c != '\n' && c != '\t') {
                if (cleaned == null) cleaned = new StringBuilder(text);
                cleaned.setCharAt(i, '\ufffd');
            }
        }
        return new Decoded(TextPreview.literal(cleaned == null ? text : cleaned.toString()),
                charset, damaged || cleaned != null);
    }

    /** Checks signatures before looking for aligned zero bytes in unmarked Unicode text.
     * @return likely encoding, or null to try strict UTF-8 then Western Windows text
     */
    private Charset unicodeEncoding() {
        var input = ByteBuffer.wrap(bytes);
        if (bytes.length >= 4) {
            int mark = input.getInt(0);
            if (mark == 0xfffe0000) return Charset.forName("UTF-32LE");
            if (mark == 0x0000feff) return Charset.forName("UTF-32BE");
        }
        if (bytes.length >= 2) {
            int mark = Short.toUnsignedInt(input.getShort(0));
            if (mark == 0xfffe) return StandardCharsets.UTF_16LE;
            if (mark == 0xfeff) return StandardCharsets.UTF_16BE;
        }
        if (bytes.length >= 3 && bytes[0] == (byte) 0xef && bytes[1] == (byte) 0xbb && bytes[2] == (byte) 0xbf)
            return StandardCharsets.UTF_8;
        int length = Math.min(8192, bytes.length);
        int[] zeros = new int[4];
        for (int i = 0; i < length; i++) if (bytes[i] == 0) zeros[i % 4]++;
        if (length >= 4 && zeros[1] + zeros[2] >= length * 0.4) {
            if (zeros[3] > zeros[0]) return Charset.forName("UTF-32LE");
            if (zeros[0] > zeros[3]) return Charset.forName("UTF-32BE");
        }
        int even = zeros[0] + zeros[2], odd = zeros[1] + zeros[3];
        if (odd > length * 0.2 && odd > even * 3) return StandardCharsets.UTF_16LE;
        if (even > length * 0.2 && even > odd * 3) return StandardCharsets.UTF_16BE;
        return null;
    }
}
