import com.sun.jna.platform.win32.Kernel32;
import net.sourceforge.tess4j.TessAPI;
import nu.pattern.OpenCV;
import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;

/**
 * Windows 分发包原生依赖验收
 *
 * @author 肖嘉威
 * @date 2026/12/16 00:09
 */
public class WindowsNativeSmoke {
    public static void main(String[] args) throws Exception {
        var database = Files.createTempFile(Path.of("."), "probe", ".db");
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = db.createStatement()) {
            statement.execute("CREATE TABLE probe (value TEXT)");
            statement.execute("INSERT INTO probe VALUES ('ok')");
            try (var rows = statement.executeQuery("SELECT value FROM probe")) {
                if (!rows.next() || !"ok".equals(rows.getString(1))) throw new AssertionError("SQLite");
            }
        } finally {
            Files.delete(database);
        }
        if (Kernel32.INSTANCE.GetCurrentProcessId() != ProcessHandle.current().pid())
            throw new AssertionError("JNA");
        OpenCV.loadLocally();
        Mat matrix = Mat.eye(3, 3, CvType.CV_8U);
        try {
            if (Core.countNonZero(matrix) != 3) throw new AssertionError("OpenCV");
        } finally {
            matrix.release();
        }
        var api = TessAPI.INSTANCE;
        var handle = api.TessBaseAPICreate();
        try {
            if (api.TessBaseAPIInit3(handle, args[0], "chi_sim+chi_sim_vert") != 0)
                throw new AssertionError("Tesseract");
        } finally {
            api.TessBaseAPIDelete(handle);
        }
    }
}
