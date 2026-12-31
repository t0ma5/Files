package files.app.pages;

import android.graphics.Bitmap;
import android.os.ParcelFileDescriptor;

// Draws files of strangers in a process that can do nothing else. It gets an open file, and gives back pictures.
interface IDrawer {
    // How many pages it has. SecurityException: it needs a password.
    int openPdf(in ParcelFileDescriptor file) = 1;
    // Width and height of each page, one after the other. 0: that page is broken.
    int[] sizes(int from, int count) = 2;
    Bitmap page(int page, int width, int height) = 3;
    // As large as it fits into this, but never larger than it is
    Bitmap picture(in ParcelFileDescriptor file, int width, int height) = 4;
    // Where the words are on a page. Five numbers for each line: which one it is, left, top, right, bottom. In the measures of sizes.
    float[] find(int page, String words) = 6;
    // All words of a page
    String text(int page) = 7;
    // A picture that moves. 0: it stands still, otherwise a number for asking for what it shows now.
    int openMoving(in ParcelFileDescriptor file, int width, int height) = 8;
    // wait: one number, how long this is shown in milliseconds. 0: it has ended.
    Bitmap moving(int number, out int[] wait) = 9;
    // Ends the process, also when it hangs
    oneway void leave() = 5;
}
