package dev.crossmacro.android.shizuku;
interface IShellService {
    void destroy() = 16777114; // reserved by Shizuku
    String tap(int x, int y) = 1;
    String text(String value) = 2;
    String keyEvent(int keyCode) = 3;
}
