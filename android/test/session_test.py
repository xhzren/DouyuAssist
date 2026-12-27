"""Run the production SessionController with a virtual main thread and no network or Android SDK."""

from pathlib import Path
from tempfile import TemporaryDirectory
import shutil
import subprocess

SRC = Path(__file__).resolve().parents[1] / "src"
APP = Path("com/dsh/douyuassist")
JAVA = ["javac"] if shutil.which("javac") else ["java", "-m", "jdk.compiler/com.sun.tools.javac.Main"]

# Only the interfaces used by the controller. No browser implementation is loaded.
STUBS = {
    "android.os.Looper": "public class Looper { public static Looper getMainLooper(){return null;} }",
    "android.os.Process": "public class Process { public static int myUid(){return 1;} }",
    "android.os.SystemClock": "public class SystemClock { public static long elapsedRealtime(){return Handler.now;} }",
    "android.net.TrafficStats": """
public class TrafficStats {
    public static final int UNSUPPORTED = -1;
    public static long getUidRxBytes(int id){return 0;}
    public static long getUidTxBytes(int id){return 0;}
}""",
    "android.os.Handler": """
public class Handler {
    public Handler(Looper looper) {}
    public static long now;
    static Runnable pending;
    static long when;
    public void removeCallbacks(Runnable task) { if (task == pending) pending = null; }
    public void postDelayed(Runnable task, long ms) {
        if (pending != null) throw new AssertionError("overlapping schedules");
        pending = task; when = now + ms;
    }
    public static void next() {
        Runnable task = pending; pending = null; now = when; task.run();
    }
    public static boolean idle() {return pending == null;}
}""",
    "org.json.JSONTokener": """
public class JSONTokener { public JSONTokener(String s) {} public Object nextValue(){return null;} }""",
    "com.dsh.douyuassist.novel.Novel": """
public class Novel {
    public String id="novel", title="test", room="12", endCondition, startMode;
    public int chunkCount=2000, progressChunk, intervalSec=30, jitterPct, hourlyCap, endCount;
    public boolean confirmSend=true;
    public long lastSentAt;
}""",
    "com.dsh.douyuassist.task.Task": """
public class Task {
    public static final String TYPE_NOVEL="novel", TYPE_TEXT="text", TYPE_JS="js", START_FROM_BEGIN="start",
      END_COUNT="count", END_LOOP="loop", END_BOOK="book", START_PROGRESS="progress";
    public java.util.List<String> novelIds=new java.util.ArrayList<>();
    public String name, type, room, payload, endCondition, startMode;
    public int intervalSec, jitterPct, hourlyCap, count;
    public boolean confirmSend;
}""",
    "com.dsh.douyuassist.web.WebViewEngine": """
public class WebViewEngine {
    public static String diagnoseGray(String state){return state;}
}""",
    "com.dsh.douyuassist.AppCore": """
import com.dsh.douyuassist.web.SendEngine;
import com.dsh.douyuassist.novel.Novel;
public class AppCore implements SendEngine {
    public Novel book = new Novel();
    public int reloads;
    public String ready="complete";
    public SendCallback callback;
    public boolean isLoggedIn(){return true;}
    public boolean checkLogin(){return false;}
    public void fireSessionChanged(){}
    public AppCore novels(){return this;}
    public Novel get(String id){return book;}
    public String chunkAt(Novel n, int i){return "line" + i;}
    public void save(){}
    public AppCore logs(){return this;}
    public void add(String s){}
    public SendEngine engine(){return this;}
    public void loadUrl(String url){reloads++;}
    public String currentUrl(){return "https://www.douyu.com/12";}
    public void setMediaEnabled(boolean enabled){}
    public boolean isMediaEnabled(){return false;}
    public void cancelPending(){}
    public void probe(EvalCallback cb){cb.onResult(ready);}
    public void sendDanmu(String text, long verifyMs, SendCallback cb){callback=cb;}
    public void evalJs(String code, EvalCallback cb){}
    public void setEventListener(EventListener l){}
}""",
}

TEST = """
import android.os.Handler;
import com.dsh.douyuassist.AppCore;
import com.dsh.douyuassist.session.SessionController;
import com.dsh.douyuassist.web.SendEngine;

class SessionTest {
    public static void main(String[] args) {
        AppCore core = new AppCore();
        SessionController session = new SessionController(core);
        session.startNovel(core.book);
        for (int i = 0; i < 1000; i++) {
            Handler.next();
            if (i == 50) {
                SendEngine.SendCallback old = core.callback;
                old.onResult("notready");
                session.pause();
                assert Handler.idle();
                session.resume();
                Handler.next();
                old.onResult("clicked");
                assert core.book.progressChunk == i;
            }
            core.callback.onResult(i == 60 ? "cleared" : "clicked");
            assert core.book.progressChunk == i + 1;
        }
        assert session.sentOk() == 1000;
        assert session.statsText().contains("其中未确认 1）");
        Handler.next();
        core.callback.onResult("unseen");
        assert core.book.progressChunk == 1000 && session.state() == SessionController.STATE_BLOCKED;
        assert Handler.idle();
        session.resume();
        Handler.next();
        session.onRendererLost();
        core.callback.onResult("clicked");
        assert core.book.progressChunk == 1000 && session.state() == SessionController.STATE_BLOCKED;
        session.resume();
        core.ready = "";
        Handler.next(); Handler.next(); Handler.next();
        assert core.reloads == 2 && session.state() == SessionController.STATE_BLOCKED;
        assert Handler.idle();
        session.stop();
        System.out.println("Passed: 1000 virtual rounds, stale retry at 51, ambiguous result, renderer loss and reload limit");
    }
}
"""

with TemporaryDirectory() as tmp:
    root = Path(tmp)
    for name, body in STUBS.items():
        path = root / (name.replace(".", "/") + ".java")
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("package " + name.rsplit(".", 1)[0] + ";\n" + body)
    (root / "SessionTest.java").write_text(TEST)
    sources = [SRC / APP / "session/SessionController.java", SRC / APP / "web/SendEngine.java"]
    subprocess.run(JAVA + ["-source", "8", "-target", "8", "-nowarn", "-d", root,
                           *sources, *root.rglob("*.java")], check=True)
    subprocess.run(["java", "-ea", "-cp", root, "SessionTest"], check=True)
