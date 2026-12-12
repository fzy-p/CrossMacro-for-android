package dev.crossmacro.android.shizuku;
import android.os.ParcelFileDescriptor;
interface IShellService {
    void destroy() = 16777114; // reserved by Shizuku
    String tap(int x, int y) = 1;
    String text(String value) = 2;
    String keyEvent(int keyCode) = 3;
    String startTouch(in ParcelFileDescriptor output, int width, int height, int rotation, in int[] stopBounds) = 4;
    String finishTouch() = 5;
    String playTouch(in ParcelFileDescriptor input, int width, int height, int rotation, long token, in @nullable ParcelFileDescriptor report, int round) = 6;
    void cancelTouch(long token) = 7;
}
