package dev.crossmacro.android.shizuku;
interface IShellService {
    String tap(int x, int y);
    String text(String value);
    String keyEvent(int keyCode);
}
