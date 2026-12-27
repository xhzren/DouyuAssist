"""Check Android's production chunker against the web implementation without an emulator."""

from base64 import b64decode, b64encode
from pathlib import Path
from tempfile import TemporaryDirectory
import json
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "android/src/com/dsh/douyuassist/novel/Chunker.java"
JAVAC = ["javac"] if shutil.which("javac") else ["java", "-m", "jdk.compiler/com.sun.tools.javac.Main"]

# Rule serialization isn't used in this test.
STUB = """
package org.json;
public class JSONObject {
    public void put(String k, Object v) {}
    public int optInt(String k, int v) { return v; }
    public String optString(String k, String v) { return v; }
    public boolean optBoolean(String k, boolean v) { return v; }
}
"""

RUNNER = r"""
import com.dsh.douyuassist.novel.Chunker;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Arrays;
import java.util.Base64;

class ChunkerTest {
    static String decode(String s) throws Exception {
        return new String(Base64.getDecoder().decode(s), "UTF-8");
    }
    public static void main(String[] args) throws Exception {
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
        String line;
        while ((line = in.readLine()) != null) {
            String[] fields = line.split("\t", -1);
            Chunker.Rule rule = new Chunker.Rule();
            rule.minLen = Integer.parseInt(fields[0]);
            rule.maxLen = Integer.parseInt(fields[1]);
            rule.keepPunct = Boolean.parseBoolean(fields[2]);
            if (!fields[3].equals("-")) rule.punct = decode(fields[3]);
            Chunker.Result r = Chunker.chunk(decode(fields[4]), rule);
            System.out.print(Arrays.toString(r.starts) + "\t" + r.chapterChunks);
            for (String chunk : r.chunks) {
                System.out.print("\t" + Base64.getEncoder().encodeToString(chunk.getBytes("UTF-8")));
            }
            System.out.println();
        }
    }
}
"""



def encode(s):
    return b64encode(s.encode()).decode()


sample = '此时，他正按照习俗，一手持蜡烛，一手持桃枝，照耀房梁、墙壁、木床等处，用桃枝敲敲打打，试图借此驱赶蛇蝎、蜈蚣等。'
inputs = [(sample, None), ('第一章 开头\n甲\n乙\n第二章 结尾\n🌸丙。', None),
          ('甲乙★丙，丁戊己', '★'), ('甲乙★丙，丁戊己', ''),
          ('甲，' + '🌸' * 37 + '。乙', None), ('「甲」——（乙）...丙？！ 丁、戊：己;庚/辛_壬“癸”🌸', None),
          ('甲乙，丙丁。’后半句', None), ('甲乙丙丁🌸' * 22, None)]
cases = [[text, dict(minLen=minimum, maxLen=limit, keepPunct=keep, punct=marks)]
         for text, marks in inputs for limit in (1, 6, 7, 20, 35, 40, 50)
         for minimum in (5, limit) for keep in (True, False)]
web = """
const {chunk} = require('./server/src/chunker');
const cases = JSON.parse(require('node:fs').readFileSync(0, 'utf8'));
process.stdout.write(JSON.stringify(cases.map(([text, rule]) => chunk(text, rule))));
"""
expected = json.loads(subprocess.check_output(['node', '-e', web], cwd=ROOT, input=json.dumps(cases).encode()))
rows = ['\t'.join([str(rule['minLen']), str(rule['maxLen']), str(rule['keepPunct']).lower(),
                   '-' if rule['punct'] is None else encode(rule['punct']), encode(text)]) for text, rule in cases]
with TemporaryDirectory() as tmp:
    root = Path(tmp)
    (root / 'JSONObject.java').write_text(STUB)
    (root / 'ChunkerTest.java').write_text(RUNNER)
    subprocess.run(JAVAC + ['-source', '8', '-target', '8', '-nowarn', '-encoding', 'UTF-8', '-d', root,
                            SOURCE, root / 'JSONObject.java', root / 'ChunkerTest.java'], check=True)
    output = subprocess.check_output(['java', '-cp', root, 'ChunkerTest'], input='\n'.join(rows).encode())
    actual = output.decode().splitlines()
    assert len(actual) == len(cases)
    for i, row in enumerate(actual):
        starts, chapters, *chunks = row.split('\t')
        assert json.loads(starts) == expected[i]['starts'], cases[i]
        assert json.loads(chapters) == expected[i]['chapterChunks'], cases[i]
        assert [b64decode(s).decode() for s in chunks] == expected[i]['chunks'], cases[i]
print(f'Passed {len(cases)} web/Android chunk, offset and chapter comparisons')
