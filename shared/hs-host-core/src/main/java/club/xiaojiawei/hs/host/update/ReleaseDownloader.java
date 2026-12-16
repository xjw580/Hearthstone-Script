package club.xiaojiawei.hs.host.update;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 下载更新文件，支持进度、取消与断点续传。
 *
 * @author 肖嘉威
 * @date 2026/11/30 17:09
 */
public final class ReleaseDownloader {
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");

    private ReleaseDownloader() {
    }

    @FunctionalInterface
    public interface ConnectionFactory {
        HttpURLConnection open(String url) throws IOException;
    }

    @FunctionalInterface
    public interface MoveFile {
        void move(File source, File destination) throws IOException;
    }

    @FunctionalInterface
    public interface Progress {
        void update(long downloadedBytes, long totalBytes);
    }

    static HttpURLConnection openResponse(ConnectionFactory connections, String address, long offset) throws IOException {
        URL url = new URL(address);
        for (int redirects = 0; redirects <= 20; redirects++) {
            checkInterrupted();
            HttpURLConnection connection = connections.open(url.toExternalForm());
            try {
                connection.setInstanceFollowRedirects(false);
                if (offset >= 0) connection.setRequestProperty("Accept-Encoding", "identity");
                if (offset > 0) connection.setRequestProperty("Range", "bytes=" + offset + "-");
                int status = connection.getResponseCode();
                if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308)
                    return connection;
                String location = connection.getHeaderField("Location");
                if (location == null) throw new IOException("更新源重定向缺少地址");
                URL next = new URL(url, location);
                if (!"https".equals(next.getProtocol()) &&
                    !("http".equals(next.getProtocol()) && "http".equals(url.getProtocol()))) {
                    throw new IOException("更新源重定向协议无效");
                }
                url = next;
            } catch (IOException | RuntimeException failure) {
                connection.disconnect();
                throw failure;
            }
            connection.disconnect();
        }
        throw new IOException("更新源重定向次数过多");
    }

    public static void download(
            String url, File destination, ConnectionFactory connections, MoveFile move, Progress progress
    ) throws IOException {
        File target = destination.getAbsoluteFile();
        File directory = target.getParentFile();
        if (directory == null || (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())) {
            throw new IOException("无法创建更新下载目录");
        }
        File partial = new File(target.getPath() + ".part");
        File sourceFile = new File(partial.getPath() + ".source");
        long offset = matchingPartial(partial, sourceFile, url) ? partial.length() : 0;
        if (offset == 0) {
            discard(partial);
            writeSource(sourceFile, url);
        }

        while (true) {
            checkInterrupted();
            HttpURLConnection connection = openResponse(connections, url, offset);
            try {
                int status = connection.getResponseCode();
                if (status == 416 && offset > 0) {
                    discard(partial);
                    offset = 0;
                    continue;
                }
                if (status != HttpURLConnection.HTTP_OK && status != HttpURLConnection.HTTP_PARTIAL) {
                    throw new IOException("下载请求失败（HTTP " + status + "）");
                }
                String type = connection.getContentType();
                if (type != null && (type.regionMatches(true, 0, "text/", 0, 5))) {
                    throw new IOException("服务器没有返回更新文件");
                }

                boolean append = status == HttpURLConnection.HTTP_PARTIAL;
                long total = connection.getContentLengthLong();
                long expected = total;
                if (append) {
                    try {
                        Matcher range = CONTENT_RANGE.matcher(String.valueOf(connection.getHeaderField("Content-Range")));
                        if (!range.matches()) throw new IOException("服务器返回无效的 Content-Range");
                        long start = Long.parseLong(range.group(1));
                        long end = Long.parseLong(range.group(2));
                        total = Long.parseLong(range.group(3));
                        expected = end - start + 1;
                        long length = connection.getContentLengthLong();
                        if (start != offset || end < start || end >= total || (length >= 0 && length != expected)) {
                            throw new IOException("服务器返回的下载范围与断点不一致");
                        }
                    } catch (IOException | NumberFormatException failure) {
                        if (offset == 0) throw new IOException("服务器返回无效的下载范围", failure);
                        discard(partial);
                        offset = 0;
                        continue;
                    }
                } else {
                    offset = 0;
                }
                long received = transfer(connection, partial, append, offset, expected, total, progress);
                if (received == 0 || (expected >= 0 && received != expected) ||
                    (total >= 0 && offset + received != total)) {
                    throw new IOException("更新文件下载不完整");
                }
                checkInterrupted();
                move.move(partial, target);
                sourceFile.delete();
                return;
            } finally {
                connection.disconnect();
            }
        }
    }

    private static long transfer(
            HttpURLConnection connection, File partial, boolean append, long offset,
            long expected, long total, Progress progress
    ) throws IOException {
        progress.update(offset, total);
        long received = 0;
        try (InputStream input = connection.getInputStream();
             BufferedOutputStream output = new BufferedOutputStream(new FileOutputStream(partial, append))) {
            byte[] buffer = new byte[8192];
            while (true) {
                checkInterrupted();
                int count = input.read(buffer);
                if (count == -1) break;
                checkInterrupted();
                if (expected >= 0 && count > expected - received) {
                    throw new IOException("下载内容超出服务器声明的长度");
                }
                output.write(buffer, 0, count);
                received += count;
                progress.update(offset + received, total);
            }
        }
        return received;
    }

    private static boolean matchingPartial(File partial, File sourceFile, String url) {
        if (!partial.isFile() || !sourceFile.isFile()) return false;
        try (RandomAccessFile file = new RandomAccessFile(sourceFile, "r")) {
            return url.equals(file.readUTF());
        } catch (IOException failure) {
            return false;
        }
    }

    private static void writeSource(File sourceFile, String url) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(sourceFile, "rw")) {
            file.setLength(0);
            file.writeUTF(url);
        }
    }

    private static void discard(File file) throws IOException {
        if (file.exists() && !file.delete()) throw new IOException("无法删除临时更新文件");
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("下载已取消");
    }
}
