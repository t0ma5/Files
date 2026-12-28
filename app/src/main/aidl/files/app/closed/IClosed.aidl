package files.app.closed;

import android.os.ParcelFileDescriptor;

// Runs with the rights of Shizuku or root. It can do only what a folder page needs.
interface IClosed {
    // Lines for list and stat: kind, size, time, name
    ParcelFileDescriptor list(String path) = 1;
    String stat(String path) = 2;
    ParcelFileDescriptor read(String path) = 3;
    ParcelFileDescriptor write(String path) = 4;
    void makeFolder(String path) = 5;
    void rename(String from, String to) = 6;
    void remove(String path) = 7;
    void setTime(String path, long time) = 8;
    long free(String path) = 9;
    // Shizuku calls this one to end the service
    void destroy() = 16777114;
}
