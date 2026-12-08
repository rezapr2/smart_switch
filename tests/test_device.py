"""End-to-end tests: drives the simulated device (see sim/) over HTTP."""
import gzip
import http.client
import json
import os
import shutil
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from urllib.parse import urlencode

SIM = sys.argv.pop(1)
WWW = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "data", "dist")
KEY = "secret-key-1"
SETUP = {"anm": "Home", "anp": "password1", "cmp": "1", "acp": KEY}


class DeviceTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp()
        with socket.socket() as s:
            s.bind(("127.0.0.1", 0))
            self.port = s.getsockname()[1]
        self.log = open(os.path.join(self.dir, "log"), "w+")
        self.process = None

    def tearDown(self):
        crashed = self.process and self.process.poll() is not None
        if self.process and not crashed:
            self.process.kill()
        if self.process:
            self.process.wait()
        self.log.seek(0)
        log = self.log.read()
        self.log.close()
        shutil.rmtree(self.dir)
        self.assertFalse(crashed, log)

    # -- helpers

    def boot(self):
        env = dict(os.environ, SIM_DIR=self.dir, SIM_PORT=str(self.port), SIM_WWW=WWW)
        self.process = subprocess.Popen([SIM], env=env, stderr=self.log)
        self.wait(lambda: True)

    def boot_configured(self, **changes):
        self.write_config({**SETUP, **changes})
        self.boot()

    def write_config(self, config):
        with open(os.path.join(self.dir, "_system_config.txt"), "w") as f:
            f.write(config if isinstance(config, str) else json.dumps(config))

    def wait(self, condition):
        for _ in range(250):
            try:
                self.sim()
                if condition():
                    return
            except (OSError, http.client.HTTPException):
                pass  # starting up
            time.sleep(0.02)
        self.fail("timed out")

    def request(self, path, args=None, method="GET", headers=None):
        connection = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
        body = urlencode(args or {})
        headers = dict(headers or {})
        if method == "POST":
            headers["Content-Type"] = "application/x-www-form-urlencoded"
            connection.request("POST", path, body, headers)
        else:
            connection.request("GET", path + ("?" + body if body else ""), headers=headers)
        response = connection.getresponse()
        result = response.status, response.read().decode()
        connection.close()
        return result

    def sim(self, **args):
        return json.loads(self.request("/__sim", args)[1])

    def call(self, path, **args):
        return self.request(path, args, headers={"X-Access-Key": KEY})

    def command(self, action, **args):
        return self.call("/command", action=action, **args)

    def db(self, action, **args):
        return self.call("/db", action=action, **args)

    def status(self):
        return json.loads(self.command("get_status")[1])

    def schedules(self):
        return json.loads(self.db("selectAll")[1])

    def add(self, rt, rl, tp=2, rp=1):
        before = int(self.db("countRecords")[1])
        self.assertEqual(self.db("appendScenario", rt=rt, tp=tp, rp=rp, rl=rl), (200, "true"))
        self.wait(lambda: int(self.db("countRecords")[1]) == before + 1)

    def clock(self, text):
        self.sim(clock="2027-03-05 " + text)
        time.sleep(0.1)

    def outputs(self, count=8):
        time.sleep(0.05)
        return self.sim()["outputs"][:count]

    def restarts(self):
        return self.sim()["restarts"]

    # -- relays

    def test_boot_switches_every_output_off(self):
        self.boot_configured(cmp="3")
        self.assertEqual(self.sim()["outputs"], "0" * 64)

    def test_relays_on_and_off(self):
        self.boot_configured()
        self.assertEqual(self.command("set_on", value="3"), (200, "true"))
        self.assertEqual(self.outputs(), "00100000")
        self.assertEqual(self.status()["relays"], "00100000")
        self.command("set_on", value="all")
        self.assertEqual(self.sim()["outputs"], "1" * 8 + "0" * 56)
        self.command("set_off", value="1")
        self.assertEqual(self.outputs(), "01111111")
        self.command("set_off", value="all")
        self.assertEqual(self.outputs(), "00000000")

    def test_all_64_relays(self):
        self.boot_configured(cmp=8)
        self.command("set_on", value="64")
        self.assertEqual(self.outputs(64), "0" * 63 + "1")
        self.command("set_on", value="all")
        self.assertEqual(self.outputs(64), "1" * 64)

    def test_bad_relay_numbers_are_rejected(self):
        self.boot_configured()
        for value in ("0", "9", "-1", "999", "abc", "", "1 ", "4294967297"):
            self.assertEqual(self.command("set_on", value=value)[0], 400, value)
        self.assertEqual(self.outputs(64), "0" * 64)
        self.assertEqual(self.command("nonsense")[0], 400)
        self.assertEqual(self.call("/command")[0], 400)

    def test_restart_with_relays_on_switches_every_module_off(self):
        self.boot_configured(cmp=8)
        self.command("set_on", value="all")
        self.outputs()
        self.sim(button=1); time.sleep(0.2); self.sim(button=0)
        self.wait(lambda: self.restarts() == 1)
        self.assertEqual(self.sim()["outputs"], "0" * 64)

    def test_relay_8_switches_itself_off_however_it_was_switched_on(self):
        self.boot_configured()
        self.clock("06:00:00")
        self.add(700, "00000001")
        for switch_on in (lambda: self.command("set_on", value="8"),
                          lambda: self.command("set_on", value="all"),
                          lambda: self.clock("07:00:00")):
            switch_on()
            self.assertEqual(self.outputs()[7], "1")
            self.sim(skip=290000)
            self.assertEqual(self.outputs()[7], "1")
            self.sim(skip=11000)
            self.assertEqual(self.outputs()[7], "0")

    def test_switching_relay_8_off_cancels_its_timer(self):
        self.boot_configured()
        self.command("set_on", value="8")
        self.sim(skip=200000)
        self.command("set_off", value="all")
        self.command("set_on", value="8")
        self.sim(skip=200000)
        self.assertEqual(self.outputs()[7], "1")

    # -- clock

    def test_clock(self):
        self.boot_configured()
        self.assertFalse(self.status()["time_valid"])
        self.assertEqual(self.command("set_datetime", year=2027, month=3, day=5, hour=7, minute=4, second=9), (200, "true"))
        self.wait(lambda: self.status()["time_valid"])
        self.assertEqual(self.command("get_device_time", type="date"), (200, "2027/3/5-7:4"))
        self.assertEqual(self.command("get_device_time", type="unix"), (200, "1804230249"))
        for bad in ({"month": 13}, {"day": 31, "month": 2}, {"hour": 24}, {"minute": "x"}, {"year": ""}):
            args = {"year": 2027, "month": 3, "day": 5, "hour": 7, "minute": 4, **bad}
            self.assertEqual(self.command("set_datetime", **args)[0], 400, bad)

    # -- schedules

    def test_each_schedule_sets_its_own_relays(self):
        self.boot_configured()
        self.clock("06:00:00")
        self.add(700, "1000000")
        self.add(800, "0100000")
        self.add(900, "0011111")
        self.clock("07:00:00")
        self.assertEqual(self.outputs(), "10000000")
        self.clock("08:00:00")
        self.assertEqual(self.outputs(), "01000000")
        self.clock("09:00:00")
        self.assertEqual(self.outputs(), "00111110")

    def test_schedules_do_not_run_at_lookalike_times(self):
        self.boot_configured()
        self.clock("00:00:00")
        self.add(1101, "1")
        for other in ("01:11:00", "11:00:00", "11:02:00", "11:10:00"):
            self.clock(other)
            self.assertEqual(self.outputs(), "00000000", other)
        self.clock("11:01:30")
        self.assertEqual(self.outputs(), "10000000")

    def test_schedule_runs_once_per_minute(self):
        self.boot_configured()
        self.clock("06:59:59")
        self.add(700, "1")
        self.clock("07:00:01")
        self.command("set_off", value="1")
        self.clock("07:00:40")
        self.clock("07:01:00")
        self.assertEqual(self.outputs(), "00000000")

    def test_unmentioned_relays_are_left_alone(self):
        self.boot_configured()
        self.clock("06:00:00")
        self.command("set_on", value="all")
        self.add(700, "x0x")
        self.clock("07:00:00")
        self.assertEqual(self.outputs(), "10111111")

    def test_one_time_schedules_run_and_are_removed_without_skipping_any(self):
        self.boot_configured()
        self.clock("06:00:00")
        self.add(700, "1xx", rp=0)
        self.add(700, "x1x", rp=0)
        self.add(1804230000, "xx1", tp=1)  # 07:00:00 that day
        self.add(800, "xxx1", rp=1)
        self.clock("07:00:00")
        self.assertEqual(self.outputs(), "11100000")
        self.assertEqual([s["rl"] for s in self.schedules()], ["xxx1"])

    def test_no_schedule_runs_while_the_clock_is_wrong(self):
        self.boot_configured()
        self.clock("06:00:00")
        self.add(700, "1")
        self.sim(clock="2000-01-01 07:00:00")
        self.assertEqual(self.outputs(), "00000000")

    def test_schedule_list_update_and_delete(self):
        self.boot_configured()
        self.assertEqual(self.schedules(), [])
        for rt in (100, 200, 300):
            self.add(rt, "1" * 64)
        self.assertEqual(self.db("updateOneRecord", id=2, rt=230, tp=2, rp=0, rl="01"), (200, "true"))
        self.wait(lambda: self.schedules()[1] == {"id": 2, "rt": 230, "tp": 2, "rp": 0, "rl": "01"})
        self.assertEqual(json.loads(self.db("selectRec", id=3)[1])["rl"], "1" * 64)
        self.assertEqual(self.db("deleteOneRecord", id=1), (200, "true"))
        self.wait(lambda: [(s["id"], s["rt"]) for s in self.schedules()] == [(2, 230), (3, 300)])
        for id in ("0", "1", "4", "114", "-1", "x", ""):
            self.assertEqual(self.db("deleteOneRecord", id=id)[0], 404, id)
        self.add(400, "1")  # takes the free place
        self.assertEqual([(s["id"], s["rt"]) for s in self.schedules()], [(1, 400), (2, 230), (3, 300)])
        self.assertEqual(self.db("deleteAll"), (200, "true"))
        self.wait(lambda: self.schedules() == [])
        self.add(500, "1")
        self.assertEqual([(s["id"], s["rt"]) for s in self.schedules()], [(1, 500)])

    def test_bad_schedules_are_rejected(self):
        self.boot_configured()
        good = {"rt": 700, "tp": 2, "rp": 1, "rl": "1"}
        for bad in ({"rl": "1" * 65}, {"rl": "1" * 3000}, {"rl": ""}, {"rt": 2400}, {"rt": 1299}, {"tp": 3}, {"rp": 9}, {"rt": ""}):
            self.assertEqual(self.db("appendScenario", **{**good, **bad})[0], 400, bad)
        self.assertEqual(self.schedules(), [])

    def test_full_schedule_table(self):
        self.boot_configured()
        limit = int(self.db("recordLimit")[1])
        for i in range(limit):
            self.add(i % 60, "1" * 64)
        self.assertEqual(self.db("appendScenario", rt=1, tp=2, rp=1, rl="1")[0], 409)
        self.assertEqual([s["id"] for s in self.schedules()], list(range(1, limit + 1)))

    def test_schedules_survive_a_restart(self):
        self.boot_configured()
        self.add(700, "101")
        self.sim(button=1); time.sleep(0.2); self.sim(button=0)
        self.wait(lambda: self.restarts() == 1)
        self.assertEqual(self.schedules()[0]["rl"], "101")

    def write_file(self, name, content):
        with open(os.path.join(self.dir, name), "wb") as f:
            f.write(content)

    def power_off(self):
        self.process.kill()
        self.process.wait()
        self.process = None

    def test_damaged_schedule_file_does_not_stop_startup(self):
        for name in ("_db_schedules.db", "_db_scenario.db"):
            for content in (b"", b"garbage", b"\xdb" + b"\xff" * 500, os.urandom(9000)):
                for old in ("_db_schedules.db", "_db_scenario.db"):
                    if os.path.exists(os.path.join(self.dir, old)):
                        os.remove(os.path.join(self.dir, old))
                self.write_file(name, content)
                self.boot_configured()
                self.assertEqual(self.sim()["ap"], "Home")
                self.assertEqual(self.schedules(), [])
                self.add(700, "1")
                self.power_off()

    @staticmethod
    def old_schedule_file(records, count=None):
        """The file as written by the original firmware."""
        data = struct.pack("<B3xIII", 0xDB, len(records) if count is None else count, 72, 8192)
        for rt, tp, rp, rl in records:
            data += struct.pack("<Ihh64s", rt, tp, rp, rl)
        return data

    def test_schedules_from_the_original_firmware_are_imported(self):
        self.write_file("_db_scenario.db", self.old_schedule_file([
            (700, 2, 1, b"1x0\0garbage left by strcpy"), (1900000000, 1, 0, b"01"), (2330, 2, 0, b"1" * 64)]))
        self.write_file("_db_schedules.new", b"left over from losing power during an import")
        expected = [{"id": 1, "rt": 700, "tp": 2, "rp": 1, "rl": "1x0"},
                    {"id": 2, "rt": 1900000000, "tp": 1, "rp": 0, "rl": "01"},
                    {"id": 3, "rt": 2330, "tp": 2, "rp": 0, "rl": "1" * 64}]
        for _ in range(2):  # the second time, from the new file
            self.boot_configured()
            self.assertEqual(self.schedules(), expected)
            self.assertEqual(sorted(n for n in os.listdir(self.dir) if n.startswith("_db")), ["_db_schedules.db"])
            self.power_off()

    def test_full_schedule_file_from_the_original_firmware_is_imported(self):
        self.write_file("_db_scenario.db", self.old_schedule_file([(i, 2, 1, b"1") for i in range(113)]))
        self.boot_configured()
        self.assertEqual([s["rt"] for s in self.schedules()], list(range(113)))

    def test_truncated_schedule_file_from_the_original_firmware(self):
        self.write_file("_db_scenario.db", self.old_schedule_file([(700, 2, 1, b"1"), (800, 2, 1, b"1")], count=5)[:-10])
        self.boot_configured()
        self.assertEqual([s["rt"] for s in self.schedules()], [700])

    def test_unusable_schedule_file_does_not_stop_startup(self):
        os.mkdir(os.path.join(self.dir, "_db_schedules.new"))  # cannot be opened as a file
        self.boot_configured()
        self.assertEqual(self.command("set_on", value="1"), (200, "true"))
        self.assertEqual(self.outputs(), "10000000")
        self.assertEqual(self.db("selectAll")[0], 503)
        self.assertEqual(self.db("deleteAll")[0], 503)

    def test_many_requests_at_once(self):
        self.boot_configured()
        self.clock("06:00:00")
        failures = []

        def worker(n):
            for i in range(40):
                try:
                    if n % 3 == 0:
                        self.db("appendScenario", rt=700, tp=2, rp=i % 2, rl="1x" * 20)
                    elif n % 3 == 1:
                        code, text = self.db("selectAll")
                        if code == 200:
                            json.loads(text)
                        self.db("deleteOneRecord", id=1)
                    else:
                        self.command("set_on", value=1 + i % 8)
                        self.sim(clock="2027-03-05 07:%02d:00" % (i % 2))
                except Exception as e:
                    failures.append(repr(e))

        threads = [threading.Thread(target=worker, args=(n,)) for n in range(9)]
        for t in threads: t.start()
        for t in threads: t.join()
        self.assertEqual(failures, [])
        for s in self.schedules():
            self.assertEqual((s["rt"], s["tp"], s["rl"]), (700, 2, "1x" * 20))

    def test_schedules_added_in_quick_succession_are_all_kept(self):
        self.boot_configured()
        for rt in range(50):
            self.assertEqual(self.db("appendScenario", rt=rt, tp=2, rp=1, rl="1x"), (200, "true"))
            self.schedules()
        self.wait(lambda: [s["rt"] for s in self.schedules()] == list(range(50)))

    def test_listing_while_a_schedule_is_being_removed(self):
        self.boot_configured()
        self.clock("06:00:00")
        for i in range(30):
            self.add(700 if i % 3 else 1200, "%02d" % i, rp=0)
        stop, failures = threading.Event(), []

        def reader():
            while not stop.is_set():
                for s in self.schedules():
                    if s["tp"] != 2 or s["rt"] not in (700, 1200):
                        failures.append(s)

        threads = [threading.Thread(target=reader) for _ in range(4)]
        for t in threads: t.start()
        self.sim(clock="2027-03-05 07:00:00")
        time.sleep(1)
        stop.set()
        for t in threads: t.join()
        self.assertEqual(failures, [])
        self.assertEqual([s["rt"] for s in self.schedules()], [1200] * 10)

    # -- access

    def test_access_password_is_required(self):
        self.boot_configured()
        for path in ("/command?action=set_on&value=1", "/db?action=deleteAll", "/heap", "/command?action=get_status"):
            for headers in ({}, {"X-Access-Key": ""}, {"X-Access-Key": "wrong-key-99"}):
                self.assertEqual(self.request(path, headers=headers)[0], 401, path)
        self.assertEqual(self.outputs(), "00000000")
        self.assertEqual(self.request("/command", {"action": "set_on", "value": 1, "key": KEY}), (200, "true"))
        self.assertEqual(self.request("/command", {"action": "set_on", "value": 2, "key": KEY}, "POST"), (200, "true"))
        self.assertEqual(self.outputs(), "11000000")

    def test_open_device_refuses_other_web_sites(self):
        self.boot_configured(acp="")
        for header in ("Origin", "Referer"):
            self.assertEqual(self.request("/command", {"action": "set_on", "value": 1}, headers={header: "http://evil.com/"})[0], 403)
        self.assertEqual(self.request("/command", {"action": "set_on", "value": 1}), (200, "true"))

    def test_configured_device_cannot_be_reconfigured_by_others(self):
        for acp in (KEY, ""):
            self.boot_configured(acp=acp)
            self.assertEqual(self.request("/configsave", SETUP, "POST")[0], 403)
            self.assertEqual(self.request("/configsave", SETUP, "POST", {"X-Access-Key": ""})[0], 403)
            self.assertEqual(self.request("/configsave")[0], 404)
            self.power_off()

    # -- configuration

    def configure(self, **args):
        return self.request("/configsave", args, "POST")

    def test_first_time_setup(self):
        self.boot()
        self.assertEqual(self.request("/config"), (200, "0"))
        self.assertEqual(self.sim()["ap"], "GoldAtlas_123456")
        self.assertEqual(self.configure(**{**SETUP, "cmp": "2", "wnm": "Router", "wnp": "p" * 63, "mbl": "0912"}), (200, "true"))
        self.wait(lambda: self.restarts() == 1)
        self.assertEqual(self.request("/config"), (200, "1"))
        state = self.sim()
        self.assertEqual((state["ap"], state["ap_password"], state["sta"]), ("Home", "password1", "Router"))
        self.assertEqual(self.status()["count"], 16)

    def test_setup_page_is_served(self):
        self.boot()
        for path, expected in (("/", b'id="root"'), ("/app.js", b"configsave"), ("/index.css", b"@font-face")):
            connection = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
            connection.request("GET", path)
            response = connection.getresponse()
            self.assertEqual((response.status, response.getheader("Content-Encoding")), (200, "gzip"), path)
            self.assertIn(expected, gzip.decompress(response.read()))
            connection.close()

    def test_longest_values_are_all_kept(self):
        self.boot()
        self.assertEqual(self.configure(anm="a" * 32, anp="b" * 63, wnm="c" * 32, wnp="d" * 64, acp=KEY, mbl="1" * 20, cmp=8), (200, "true"))
        self.wait(lambda: self.restarts() == 1)
        with open(os.path.join(self.dir, "_system_config.txt")) as f:
            saved = json.load(f)
        self.assertEqual((len(saved["anm"]), len(saved["anp"]), len(saved["wnm"]), len(saved["wnp"]), saved["cmp"]), (32, 63, 32, 64, 8))
        self.assertEqual(self.status()["count"], 64)

    def test_module_count_left_blank_means_one_module(self):
        self.boot()
        self.assertEqual(self.configure(anm="Home", anp="password1", acp=KEY, cmp=""), (200, "true"))
        self.wait(lambda: self.restarts() == 1)
        self.command("set_on", value="all")
        self.assertEqual(self.outputs(), "11111111")

    def test_invalid_setup_is_refused_and_changes_nothing(self):
        self.boot()
        self.assertEqual(self.configure()[0], 400)
        for bad in ({"anm": ""}, {"anm": "x" * 33}, {"anp": "short"}, {"anp": "x" * 64}, {"wnm": "x" * 33}, {"wnp": "x" * 65},
                    {"cmp": "0"}, {"cmp": "9"}, {"cmp": "x"}, {"acp": "short"}, {"acp": ""}, {"mbl": "1" * 21}):
            self.assertEqual(self.configure(**{**SETUP, **bad}), (400, "invalid:" + next(iter(bad))), bad)
        self.assertEqual(self.request("/configsave", SETUP, "POST", {"Origin": "http://evil.com"})[0], 403)
        self.sim(skip=10000)
        time.sleep(0.1)
        self.assertEqual(self.restarts(), 0)
        self.assertEqual(self.request("/config"), (200, "0"))

    def test_setup_without_access_password_must_be_explicit(self):
        self.boot()
        self.assertEqual(self.configure(**{**SETUP, "acp": "", "open": "1"}), (200, "true"))
        self.wait(lambda: self.restarts() == 1)
        self.assertEqual(self.request("/command", {"action": "set_on", "value": 1}), (200, "true"))

    def test_configuration_from_the_original_firmware(self):
        self.write_config('{"mbl":"0912","anm":"Old","anp":"password1","wnm":"no","wnp":"no","cmp":"2"}')
        self.boot()
        state = self.sim()
        self.assertEqual((state["ap"], state["sta"]), ("Old", ""))
        self.assertEqual(json.loads(self.request("/command?action=get_status")[1])["count"], 16)

    def test_unusable_configuration_returns_to_setup(self):
        for config in ("", "null", "{", "garbage", '{"anm":"x","anp":"short"}', '{"anm":5,"anp":[]}'):
            self.write_config(config)
            self.boot()
            self.assertEqual(self.request("/config"), (200, "0"), config)
            self.assertEqual(self.sim()["ap"], "GoldAtlas_123456")
            self.power_off()

    def test_power_loss_while_saving(self):
        self.write_config(SETUP)
        os.rename(os.path.join(self.dir, "_system_config.txt"), os.path.join(self.dir, "_system_config.new"))
        self.boot()
        self.assertEqual(self.sim()["ap"], "Home")

    # -- button

    def test_short_press_restarts_and_keeps_settings(self):
        self.boot_configured()
        self.sim(button=1); time.sleep(0.2); self.sim(button=0)
        self.wait(lambda: self.restarts() == 1)
        self.assertEqual(self.request("/config"), (200, "1"))

    def test_long_press_erases_settings_and_schedules(self):
        self.boot_configured()
        self.add(700, "1")
        self.sim(button=1); time.sleep(0.2); self.sim(skip=10500); self.sim(button=0)
        self.wait(lambda: self.restarts() == 1)
        self.assertEqual(self.request("/config"), (200, "0"))
        self.assertEqual(self.request("/db?action=countRecords"), (200, "0"))


if __name__ == "__main__":
    unittest.main()
