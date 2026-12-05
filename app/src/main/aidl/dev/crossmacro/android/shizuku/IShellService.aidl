package dev.crossmacro.android.shizuku;
interface IShellService {
    void destroy() = 16777114; // reserved by Shizuku
    String tap(int x, int y) = 1;
    String text(String value) = 2;
    String keyEvent(int keyCode) = 3;
    String swipe(int x1, int y1, int x2, int y2, int durationMs) = 4;
    String expandNotifications() = 5;
    String startCapture() = 6;
    int stopCapture() = 7;
    String readCapture(int offset) = 8;
    void clearGesture() = 9;
    void appendGesture(String chunk) = 10;
    String playGesture() = 11;
    oneway void cancelGesture() = 12;
    String captureReport() = 13;
    String playReport() = 14;
}
