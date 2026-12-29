package android.print;

import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import java.io.File;

/**
 * Cleanly exports a PrintDocumentAdapter (e.g. from WebView.createPrintDocumentAdapter)
 * to a local PDF file using package-private constructors of LayoutResultCallback and
 * WriteResultCallback without reflection.
 */
public final class PrintToPdfHelper {

    public interface Callback {
        void onComplete(File file);
        void onError(String message);
    }

    private PrintToPdfHelper() {}

    public static void exportToFile(
            final PrintDocumentAdapter adapter,
            final File outputFile,
            final PrintAttributes attributes,
            final Callback callback
    ) {
        final CancellationSignal signal = new CancellationSignal();
        adapter.onStart();
        adapter.onLayout(null, attributes, signal, new PrintDocumentAdapter.LayoutResultCallback() {
            @Override
            public void onLayoutFinished(PrintDocumentInfo info, boolean changed) {
                try {
                    File parent = outputFile.getParentFile();
                    if (parent != null && !parent.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        parent.mkdirs();
                    }
                    if (outputFile.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        outputFile.delete();
                    }
                    final ParcelFileDescriptor pfd = ParcelFileDescriptor.open(
                            outputFile,
                            ParcelFileDescriptor.MODE_CREATE
                                    | ParcelFileDescriptor.MODE_TRUNCATE
                                    | ParcelFileDescriptor.MODE_WRITE_ONLY
                    );
                    adapter.onWrite(
                            new PageRange[]{PageRange.ALL_PAGES},
                            pfd,
                            signal,
                            new PrintDocumentAdapter.WriteResultCallback() {
                                @Override
                                public void onWriteFinished(PageRange[] pages) {
                                    closeQuietly(pfd);
                                    adapter.onFinish();
                                    callback.onComplete(outputFile);
                                }

                                @Override
                                public void onWriteFailed(CharSequence error) {
                                    closeQuietly(pfd);
                                    adapter.onFinish();
                                    callback.onError(error != null ? error.toString() : "Write failed");
                                }

                                @Override
                                public void onWriteCancelled() {
                                    closeQuietly(pfd);
                                    adapter.onFinish();
                                    callback.onError("Cancelled");
                                }
                            }
                    );
                } catch (Exception e) {
                    adapter.onFinish();
                    callback.onError(e.getMessage() != null ? e.getMessage() : "Could not open output file");
                }
            }

            @Override
            public void onLayoutFailed(CharSequence error) {
                adapter.onFinish();
                callback.onError(error != null ? error.toString() : "Layout failed");
            }

            @Override
            public void onLayoutCancelled() {
                adapter.onFinish();
                callback.onError("Cancelled");
            }
        }, null);
    }

    private static void closeQuietly(ParcelFileDescriptor pfd) {
        try {
            pfd.close();
        } catch (Exception ignored) {
        }
    }
}
