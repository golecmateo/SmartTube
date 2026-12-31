package com.google.android.exoplayer2.source.sabr.parser.ump;

import androidx.annotation.NonNull;

import com.google.android.exoplayer2.extractor.ExtractorInput;

import java.io.ByteArrayInputStream;
import java.io.IOException;

public class UMPDecoder {
    // Reused across reads on this decoder's single loader thread to avoid per-varint byte[] and per-part UMPPart allocations.
    private final byte[] scratchByte = new byte[1];
    private final UMPPart reusablePart = new UMPPart(0, 0, null);

    public UMPPart decode(@NonNull ExtractorInput extractorInput) {
        try {
            int partType = (int) readVarInt(extractorInput);
            if (partType == -1) {
                return null;
            }

            int partSize = (int) readVarInt(extractorInput);
            if (partSize == -1) {
                throw new IllegalStateException("Unexpected EOF while reading part size");
            }

            return reusablePart.reset(partType, partSize, extractorInput);
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    public long readVarInt(ExtractorInput input) throws IOException, InterruptedException {
        // https://web.archive.org/web/20250430054327/https://github.com/gsuberland/UMP_Format/blob/main/UMP_Format.md
        // https://web.archive.org/web/20250429151021/https://github.com/davidzeng0/innertube/blob/main/googlevideo/ump.md
        byte[] buffer = scratchByte;
        if (!input.readFully(buffer, 0, 1, true)) {
            // Expected EOF
            return -1;
        }

        int first = buffer[0] & 0xFF; // convert to unsigned (0..255)
        int size = varIntSize(first);
        if (size == 1) {
            return first;
        }

        long result = 0;
        int shift = 0;

        if (size != 5) {
            shift = 8 - size;
            int mask = (1 << shift) - 1;
            result = first & mask;
        }

        for (int i = 1; i < size; i++) {
            if (!input.readFully(buffer, 0, 1, true)) {
                return -1;
            }
            long byteInt = buffer[0] & 0xFF;
            result |= byteInt << shift;
            shift += 8;
        }

        return result;
    }

    public long readVarInt(ByteArrayInputStream inputStream) throws IOException, InterruptedException {
        int first = inputStream.read();
        if (first == -1) {
            return -1;
        }

        int size = varIntSize(first);
        if (size == 1) {
            return first;
        }

        long result = 0;
        int shift = 0;

        if (size != 5) {
            shift = 8 - size;
            int mask = (1 << shift) - 1;
            result = first & mask;
        }

        for (int i = 1; i < size; i++) {
            int next = inputStream.read();
            if (next == -1) {
                return -1;
            }
            result |= ((long) next) << shift;
            shift += 8;
        }

        return result;
    }

    private static int varIntSize(int byteInt) {
        return byteInt < 128 ? 1 : byteInt < 192 ? 2 : byteInt < 224 ? 3 : byteInt < 240 ? 4 : 5;
    }
}
