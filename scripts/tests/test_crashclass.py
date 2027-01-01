# -*- coding: utf-8 -*-
"""crashclass.py 的单测：崩溃总闸按包归属与分类（Java / 原生带应用帧 / 进程刚起的启动竞争 / 分不了类）。

夹具是两次整跑里真实的崩溃日志：2027-01-02 批 4 第 4 轮（libperfetto_hprof 线程）、2027-01-01 批 3（libadbconnection 线程、
Cmdline 还是 <pre-initialized>），以及同一份崩溃的 tombstone 文件（节选）。

跑法（项目根目录）：python -m unittest discover -s scripts/tests -v
"""
import io
import os
import subprocess
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(os.path.dirname(HERE), "device"))

import crashclass  # noqa: E402

PKG = "io.github.deserthouse.opticon"
FIX = os.path.join(HERE, "fixtures", "crashes")
SCRIPT = os.path.join(os.path.dirname(HERE), "device", "crashclass.py")


def fixture(name):
    return io.open(os.path.join(FIX, name), encoding="utf-8").read()


PERFETTO = fixture("perfetto_hprof-attach.log")
ADBCONN = fixture("adbconnection-preinit.log")
TOMBSTONE = fixture("tombstone_perfetto_hprof.txt")

JAVA = """01-01 20:00:00.000  1000  1000 E AndroidRuntime: FATAL EXCEPTION: main
01-01 20:00:00.000  1000  1000 E AndroidRuntime: Process: io.github.deserthouse.opticon, PID: 1000
01-01 20:00:00.000  1000  1000 E AndroidRuntime: java.lang.RuntimeException: boom
01-01 20:00:00.000  1000  1000 E AndroidRuntime: \tat io.github.deserthouse.opticon.ui.MainActivity.onCreate(MainActivity.kt:10)
"""


def kinds(text, pkg=PKG):
    """每条记录的类别（本包的）或 '-'（别的进程），加上汇总行与退出码。"""
    lines, summary, rc = crashclass.classify(text, pkg)
    out = []
    for l in lines:
        if " 本包 " in l:
            out.append(l.split(" 本包 ", 1)[1].split(" ")[0])
        else:
            out.append("-")
    return out, summary, rc


class Attribution(unittest.TestCase):
    def test_real_crash_is_attributed_to_the_package_and_classified_startup(self):
        self.assertEqual(kinds(PERFETTO), (["startup"], "attributed=1 app=0 env=1", 0))

    def test_real_crash_before_cmdline_was_set_is_attributed_by_thread_name(self):
        self.assertEqual(kinds(ADBCONN), (["startup"], "attributed=1 app=0 env=1", 0))

    def test_tombstone_file_counts_only_the_faulting_thread(self):
        # 节选里带着主线程的栈（解释器执行应用代码，帧在 /data/app 下）；它不是出错的线程，不能算成应用帧
        self.assertEqual(kinds(TOMBSTONE), (["startup"], "attributed=1 app=0 env=1", 0))

    def test_another_package_is_not_attributed(self):
        self.assertEqual(kinds(PERFETTO, "com.android.systemui"), (["-"], "attributed=0 app=0 env=0", 0))

    def test_empty_input(self):
        self.assertEqual(kinds(""), ([], "attributed=0 app=0 env=0", 0))

    def test_libc_line_without_tombstone_is_attributed_by_process_name_and_counts_as_unknown(self):
        text = "01-01 20:14:49.443 18859 18862 F libc    : Fatal signal 6 (SIGABRT), code -6 (SI_TKILL), fault addr 0 in tid 18862 (rthouse.opticon), pid 18859 (rthouse.opticon)\n"
        self.assertEqual(kinds(text), (["unknown"], "attributed=1 app=1 env=0", 1))


class Classification(unittest.TestCase):
    def test_java_crash_of_the_package_fails_the_gate(self):
        self.assertEqual(kinds(JAVA), (["java"], "attributed=1 app=1 env=0", 1))

    def test_java_crash_of_another_process_does_not(self):
        self.assertEqual(kinds(JAVA.replace(PKG, "com.example.other")), (["-"], "attributed=0 app=0 env=0", 0))

    def test_native_crash_with_an_app_frame_fails_the_gate_even_when_the_process_is_young(self):
        text = PERFETTO.replace(
            "#05 pc 0000000000028b63  /apex/com.android.art/lib64/libperfetto_hprof.so",
            "#05 pc 0000000000028b63  /data/app/~~XYZ/io.github.deserthouse.opticon-abc/lib/x86_64/libhelper.so (Java_io_github_deserthouse_opticon_Helper_init+52)")
        self.assertIn("/data/app/", text)
        self.assertEqual(kinds(text), (["native"], "attributed=1 app=1 env=0", 1))

    def test_native_crash_in_a_process_older_than_the_startup_window_fails_the_gate(self):
        text = PERFETTO.replace("Process uptime: 1s", "Process uptime: 9s")
        self.assertIn("Process uptime: 9s", text)
        self.assertEqual(kinds(text), (["native"], "attributed=1 app=1 env=0", 1))

    def test_young_process_with_system_frames_but_not_the_known_signature_is_unknown(self):
        text = PERFETTO.replace("art::Runtime::AttachCurrentThread", "art::Runtime::SomeOtherFunction")
        self.assertNotIn("AttachCurrentThread", text)
        self.assertEqual(kinds(text), (["unknown"], "attributed=1 app=1 env=0", 1))

    def test_two_known_crashes_are_both_environment_and_still_pass(self):
        self.assertEqual(kinds(ADBCONN + PERFETTO), (["startup", "startup"], "attributed=2 app=0 env=2", 0))

    def test_a_java_crash_next_to_a_known_one_fails(self):
        kinds_ = kinds(ADBCONN + JAVA)
        self.assertEqual(kinds_[1:], ("attributed=2 app=1 env=1", 1))
        self.assertEqual(kinds_[0], ["startup", "java"])


class CommandLine(unittest.TestCase):
    def test_exit_code_and_summary_line(self):
        p = subprocess.run([sys.executable, SCRIPT, PKG], input=PERFETTO.encode("utf-8"), capture_output=True)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertEqual(p.stdout.decode("utf-8").strip().splitlines()[-1], "attributed=1 app=0 env=1")
        p = subprocess.run([sys.executable, SCRIPT, PKG], input=JAVA.encode("utf-8"), capture_output=True)
        self.assertEqual(p.returncode, 1)
        p = subprocess.run([sys.executable, SCRIPT], capture_output=True)
        self.assertEqual(p.returncode, 2)


if __name__ == "__main__":
    unittest.main()
