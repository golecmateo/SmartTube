package com.google.android.exoplayer2.source.sabr.parser.ump;

import androidx.annotation.NonNull;

import com.google.android.exoplayer2.extractor.ExtractorInput;

import java.io.ByteArrayInputStream;
import java.io.IOException;

/**
 * Zero-allocation UMP frame decoder with 1-cycle ARM CLZ branchless VarInt length calculation
 * and single bulk {@code readFully()} instead of byte-by-byte reads.
 */
public class UMPDecoder {
    // Reused across reads on this decoder's single loader thread (0 per-varint / per-part allocs).
    private final byte[] scratchBytes = new byte[5];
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
        byte[] buf = scratchBytes;
        if (!input.readFully(buf, 0, 1, true)) {
            return -1;
        }

        int first = buf[0] & 0xFF;
        int size = varIntSize(first);
        if (size == 1) {
            return first;
        }

        // Single bulk read for remaining 1..4 bytes (replaces up to 4 virtual byte-by-byte calls).
        if (!input.readFully(buf, 1, size - 1, true)) {
            return -1;
        }

        long result = 0;
        int shift = 0;
        if (size != 5) {
            shift = 8 - size;
            result = first & ((1 << shift) - 1);
        }

        for (int i = 1; i < size; i++) {
            result |= ((long) (buf[i] & 0xFF)) << shift;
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
            result = first & ((1 << shift) - 1);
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

    /**
     * Branchless 1-cycle ARM CLZ VarInt prefix-length calculation:
     * 0..127 -> 1, 128..191 -> 2, 192..223 -> 3, 224..239 -> 4, 240..255 -> 5.
     */
    public static int varIntSize(int byteInt) {
        int clz = Integer.numberOfLeadingZeros(~((byteInt & 0xFF) << 24));
        return clz >= 4 ? 5 : (clz + 1);
    }
}
