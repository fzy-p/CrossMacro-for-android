package dev.crossmacro.android.shizuku;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.util.Locale;

public class TouchTraceTest {
    private final TouchTrace trace = new TouchTrace(new int[]{0, 1000, 0, 2000});
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final DataOutputStream out = new DataOutputStream(bytes);

    private void event(int ms, int type, int code, int value) throws IOException {
        trace.accept(String.format(Locale.ROOT, "[  67.%06d] %04x %04x %08x",
                ms * 1000, type, code, value), out);
    }

    @Test public void liftAndRetouchPreserveTimeSlotAndPosition() throws IOException {
        event(10, 3, 57, 42); event(10, 3, 53, 100); event(10, 3, 54, 1000); event(10, 0, 0, 0);
        event(25, 3, 53, 250); event(25, 0, 0, 0);
        event(31, 3, 57, -1); event(31, 0, 0, 0);
        event(99, 3, 57, 43); event(99, 3, 53, 800); event(99, 0, 0, 0);
        event(121, 3, 57, -1); event(121, 0, 0, 0);
        DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        int[] offsets = {0, 15, 21, 89, 111};
        float[] xs = {.1f, .25f, -1f, .8f, -1f};
        for (int i = 0; i < offsets.length; i++) {
            assertEquals(offsets[i], input.readInt());
            assertEquals(xs[i] < 0 ? 0 : 1, input.readUnsignedByte());
            if (xs[i] >= 0) {
                assertEquals(0, input.readUnsignedByte());
                assertEquals(i < 3 ? 42 : 43, input.readInt());
                assertEquals(xs[i], input.readFloat(), .0001f);
                assertEquals(.5f, input.readFloat(), .0001f);
            }
        }
        assertTrue(trace.complete);
        assertEquals(-1, input.read());
    }
    @Test public void stopTapIsExcludedAfterRelease() throws IOException {
        trace.setStopArea(1001, 2001, 0, new int[]{0, 0, 100, 100});
        event(10, 3, 57, 1); event(10, 3, 53, 800); event(10, 3, 54, 700); event(10, 0, 0, 0);
        event(30, 3, 57, -1); event(30, 0, 0, 0);
        int length = bytes.size();
        event(90, 3, 57, 2); event(90, 3, 53, 50); event(90, 3, 54, 50); event(90, 0, 0, 0);
        event(100, 3, 57, -1); event(100, 0, 0, 0);
        assertEquals(length, bytes.size());
        assertTrue(trace.complete);
    }

    @Test public void droppedFramesInvalidateRecording() throws IOException {
        assertThrows(IOException.class, () -> event(10, 0, 3, 0));
    }
}
