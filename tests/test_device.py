"""End-to-end tests: drives the simulated device (see sim/) over HTTP."""
import datetime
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
PANEL_SIM = os.environ.get("SIM_PANEL")  # built as the touch panel, by run.sh
OTA = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "scripts", "ota.py")
SIGNING_KEY = os.environ["SMART_SWITCH_SIGNING_KEY"]  # made for the tests by run.sh
KEY = "secret-key-1"
SETUP = {"anm": "Home", "anp": "password1", "cmp": "1", "acp": KEY}


class Device(unittest.TestCase):
    """Runs a simulated device. Tests are in the classes below."""
    program = SIM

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
        env = dict(os.environ, SIM_DIR=self.dir, SIM_PORT=str(self.port))
        self.process = subprocess.Popen([self.program], env=env, stderr=self.log)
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

    def pass_time(self, seconds):
        for _ in range(seconds):
            self.sim(skip=1000)
            time.sleep(0.02)

    def clock(self, text, tz=210):
        """Sets the device clock from the phone, as the app does."""
        date, time_ = text.split(" ") if "-" in text else ("2027-03-05", text)
        year, month, day = map(int, date.split("-"))
        hour, minute, second = map(int, time_.split(":"))
        self.assertEqual(
            self.command("set_datetime", year=year, month=month, day=day, hour=hour, minute=minute,
                         second=second, tz=tz),
            (200, "true"),
        )
        expected = datetime.datetime(year, month, day, hour, minute, second,
                                     tzinfo=datetime.timezone.utc).timestamp()
        self.wait(lambda: self.status()["time_valid"] and abs(self.device_unix() - expected) <= 2)

    def device_unix(self):
        return int(self.command("get_device_time", type="unix")[1])

    def outputs(self, count=8):
        """The state of the relays once they have all been switched."""
        latest, since = None, time.time()
        while time.time() - since < 0.2:
            now = self.sim()["outputs"]
            if now != latest:
                latest, since = now, time.time()
            time.sleep(0.02)
        return latest[:count]

    def press(self, seconds):
        self.sim(button=1)
        time.sleep(0.1)
        self.sim(skip=int(seconds * 1000))
        time.sleep(0.05)
        self.sim(button=0)
        time.sleep(0.1)

    def restart(self):
        before = self.restarts()
        self.press(2)
        self.wait(lambda: self.restarts() == before + 1)

    def crash(self):
        before = self.restarts()
        self.sim(crash=1)
        self.wait(lambda: self.restarts() == before + 1)

    def restarts(self):
        return self.sim()["restarts"]


class DeviceTest(Device):
    """Relays in modules of 8, as on black boards."""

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
        self.assertEqual(self.outputs(64), "1" * 8 + "0" * 56)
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
        self.command("set_off", value="all")
        self.assertEqual(self.outputs(64), "0" * 64)
        self.assertEqual(self.sim()["most_at_once"], 1)

    def test_relays_are_switched_one_after_another(self):
        self.boot_configured()
        start = time.time()
        self.command("set_on", value="all")
        self.assertEqual(self.outputs(), "1" * 8)
        self.assertGreater(time.time() - start, 7 * 0.06)
        self.clock("06:00:00")
        self.add(700, "01010101")
        self.clock("07:00:00")
        self.assertEqual(self.outputs(), "01010101")
        state = self.sim()
        self.assertEqual((state["most_at_once"], state["switched"]), (1, 64 + 8 + 4))

    def test_noise_on_the_outputs_is_corrected(self):
        self.boot_configured()
        self.command("set_on", value="2")
        self.assertEqual(self.outputs(), "01000000")
        self.sim(noise=1)
        self.sim(noise=4)
        self.wait(lambda: self.sim()["outputs"][:8] == "01000000")

    def test_bad_relay_numbers_are_rejected(self):
        self.boot_configured()
        for value in ("0", "9", "-1", "999", "abc", "", "1 ", "4294967297"):
            self.assertEqual(self.command("set_on", value=value)[0], 400, value)
        self.assertEqual(self.outputs(64), "0" * 64)
        self.assertEqual(self.command("nonsense")[0], 400)
        self.assertEqual(self.call("/command")[0], 400)

    # -- restarts

    def test_relays_stay_as_they_are_through_a_restart(self):
        self.boot_configured(cmp=8)
        for relay in (1, 3, 32, 33, 64):
            self.command("set_on", value=relay)
        before = self.outputs(64)
        self.assertEqual(before.count("1"), 5)
        for restart in (self.restart, self.crash):
            restart()
            state = self.sim()
            self.assertEqual((state["outputs"], state["switched"]), (before, 0))  # without so much as a blink
            self.assertEqual(self.status()["relays"], before)
        self.command("set_off", value=1)
        self.assertEqual(self.outputs(64), "0" + before[1:])

    def test_relays_stay_as_they_are_through_an_update(self):
        self.boot_configured()
        self.command("set_on", value=3)
        self.assertEqual(self.outputs(), "00100000")
        self.assertEqual(self.ota(self.firmware())[0], 0)
        state = self.sim()
        self.assertEqual((state["restarts"], state["outputs"][:8], state["switched"]), (1, "00100000", 0))

    def test_restart_while_switching_carries_on(self):
        self.boot_configured(cmp=8)
        self.command("set_on", value="all")
        time.sleep(1)
        self.crash()
        self.assertEqual(self.outputs(64), "1" * 64)
        self.assertEqual(self.sim()["most_at_once"], 1)

    def test_power_cut_leaves_every_relay_off(self):
        self.boot_configured(cmp=8)
        self.command("set_on", value="all")
        self.outputs(64)
        self.power_off()
        self.boot()
        self.assertEqual(self.sim()["outputs"], "0" * 64)
        self.assertEqual(self.status()["restarts"], 0)

    def test_relays_stay_off_if_the_device_keeps_crashing(self):
        self.boot_configured()
        self.command("set_on", value=1)
        self.assertEqual(self.outputs(), "10000000")
        for expected in ("10000000", "10000000", "00000000"):
            self.crash()
            self.assertEqual(self.outputs(), expected)
        self.command("set_on", value=2)
        self.assertEqual(self.outputs(), "01000000")  # can still be used
        for _ in range(62):  # and is trusted again after running for a while
            self.sim(skip=1000)
            time.sleep(0.01)
        time.sleep(1.2)
        self.crash()
        self.assertEqual(self.outputs(), "01000000")

    def test_relay_8_still_switches_itself_off_after_a_restart(self):
        self.boot_configured()
        self.command("set_on", value=8)
        self.outputs()
        self.sim(skip=200000)
        time.sleep(1.2)
        self.restart()
        self.assertEqual(self.outputs()[7], "1")
        self.sim(skip=90000)
        self.assertEqual(self.outputs()[7], "1")
        self.sim(skip=12000)
        self.assertEqual(self.outputs()[7], "0")

    def test_status_explains_restarts(self):
        self.boot_configured()
        status = self.status()
        self.assertEqual((status["restarts"], status["crashes"], status["restart_reason"]), (0, 0, "Power On"))
        self.assertNotIn("last_crash", status)
        self.assertTrue(status["storage_ok"])
        self.crash()
        self.restart()
        status = self.status()
        self.assertEqual((status["restarts"], status["crashes"], status["restart_reason"]), (2, 1, "Software/System restart"))
        self.assertEqual(status["last_crash"], "reason 2, exception 28 at 0x40201234")
        self.wait(lambda: self.status()["uptime"] >= 1)

    # -- Wi-Fi

    def test_home_wifi_is_retried_less_and_less_often(self):
        self.boot_configured(wnm="Router", wnp="password2")
        self.assertEqual(self.sim()["sta"], "Router")
        for _ in range(120):  # an hour without the router
            self.sim(skip=30000)
            time.sleep(0.01)
        state = self.sim()
        self.assertLess(state["attempts"], 20)
        self.assertLessEqual(abs(state["attempts"] - state["given_up"]), 1)
        self.sim(router=1)
        for _ in range(12):
            self.sim(skip=30000)
            time.sleep(0.01)
        self.assertTrue(self.status()["wifi"])

    def test_without_home_wifi_nothing_is_tried(self):
        self.boot_configured()
        self.sim(skip=600000)
        time.sleep(0.1)
        self.assertEqual(self.sim()["attempts"], 0)

    # -- timers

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

    def test_clock_can_be_set_from_phone(self):
        self.boot_configured()
        self.assertFalse(self.status()["time_valid"])
        self.assertEqual(self.command("set_datetime", year=2027, month=3, day=5, hour=7, minute=4, second=9, tz=210), (200, "true"))
        self.wait(lambda: self.status()["time_valid"])
        self.assertEqual(self.command("get_device_time", type="date"), (200, "2027/3/5-7:4"))
        self.assertAlmostEqual(self.device_unix(), 1804230249, delta=3)
        self.assertAlmostEqual(self.status()["time"], 1804230249, delta=3)
        # Without a time zone it still sets the clock (older apps do not send one).
        self.assertEqual(self.command("set_datetime", year=2027, month=3, day=5, hour=7, minute=4, second=9), (200, "true"))
        self.wait(lambda: abs(self.device_unix() - 1804230249) <= 3)
        for bad in ({"month": 13}, {"day": 31, "month": 2}, {"hour": 24}, {"minute": "x"}, {"year": ""},
                    {"year": 2000}, {"year": 2100}, {"tz": 841}, {"tz": -721}, {"tz": "x"}):
            args = {"year": 2027, "month": 3, "day": 5, "hour": 7, "minute": 4, **bad}
            self.assertEqual(self.command("set_datetime", **args)[0], 400, bad)
        self.assertAlmostEqual(self.device_unix(), 1804230249, delta=3)

    def test_clock_runs_on_after_being_set(self):
        self.boot_configured()
        self.clock("06:00:00")
        before = self.device_unix()
        self.sim(skip=30000)
        time.sleep(0.05)
        self.assertAlmostEqual(self.device_unix() - before, 30, delta=2)

    def test_clock_survives_restarts_but_not_a_power_cut(self):
        self.boot_configured()
        self.clock("06:00:00")
        before = self.device_unix()
        for restart in (self.restart, self.crash):
            restart()
            self.assertTrue(self.status()["time_valid"])
            self.assertAlmostEqual(self.device_unix(), before, delta=3)
        self.power_off()
        self.boot()
        self.assertFalse(self.status()["time_valid"])
        self.assertEqual(self.status()["time"], 0)
        self.assertEqual(self.command("get_device_time", type="unix"), (200, "0"))

    def test_ntp_sets_the_clock_using_the_saved_time_zone(self):
        self.boot_configured(wnm="Router", wnp="password2")
        self.clock("06:00:00")
        self.wait(lambda: self.read_file("_system_tz.txt") == "210")
        self.power_off()
        self.boot()
        self.assertFalse(self.status()["time_valid"])
        # 03:34:09 UTC is 07:04:09 at UTC+03:30.
        self.sim(router=1, ntp="2027-03-05 03:34:09")
        self.wait(lambda: self.status()["wifi"] and self.status()["time_valid"])
        self.assertEqual(self.command("get_device_time", type="date"), (200, "2027/3/5-7:4"))
        self.assertAlmostEqual(self.device_unix(), 1804230249, delta=3)
        state = self.sim()
        self.assertGreaterEqual(state["ntp_calls"], 1)
        self.assertEqual(state["ntp_tz"], "UTC0")
        self.assertEqual(len(state["ntp_servers"].split()), 3)
        self.assertIn("ntp.day.ir", state["ntp_servers"].split())

    def test_ntp_waits_for_a_time_zone(self):
        self.boot_configured(wnm="Router", wnp="password2")
        self.sim(router=1, ntp="2027-03-05 03:34:09")
        self.wait(lambda: self.status()["wifi"])
        self.pass_time(3)
        self.assertFalse(self.status()["time_valid"])
        self.assertGreaterEqual(self.sim()["ntp_calls"], 1)

    def test_ntp_corrects_the_clock_and_ignores_implausible_time(self):
        self.boot_configured(wnm="Router", wnp="password2")
        self.clock("06:00:00")
        self.sim(router=1, ntp="2000-01-01 07:00:00")  # outside the supported range
        self.wait(lambda: self.status()["wifi"])
        self.pass_time(4)
        self.assertTrue(self.status()["time_valid"])
        self.assertRegex(self.command("get_device_time", type="date")[1], "^2027/3/5-6:0")
        self.sim(ntp="2027-03-05 04:00:00")  # 07:30 local
        target = datetime.datetime(2027, 3, 5, 7, 30, tzinfo=datetime.timezone.utc).timestamp()
        self.wait(lambda: self.status()["time_valid"] and abs(self.device_unix() - target) <= 2)
        self.assertEqual(self.command("get_device_time", type="date"), (200, "2027/3/5-7:30"))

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
        self.clock("06:59:30")
        self.add(700, "1")
        self.clock("07:00:01")
        self.assertEqual(self.outputs(), "10000000")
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

    def test_no_schedule_runs_while_the_clock_is_not_set(self):
        self.boot_configured()
        self.clock("06:00:00")
        self.add(700, "1")
        self.power_off()
        self.boot()
        self.assertFalse(self.status()["time_valid"])
        self.pass_time(3)
        self.assertEqual(self.outputs(), "00000000")
        self.clock("07:00:00")
        self.assertEqual(self.outputs(), "10000000")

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
        self.restart()
        self.assertEqual(self.schedules()[0]["rl"], "101")

    def write_file(self, name, content):
        with open(os.path.join(self.dir, name), "wb") as f:
            f.write(content)

    def read_file(self, name):
        try:
            with open(os.path.join(self.dir, name)) as f:
                return f.read()
        except FileNotFoundError:
            return None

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

    def damage(self, name, start, data):
        path = os.path.join(self.dir, name)
        with open(path, "rb") as f:
            content = bytearray(f.read())
        content[start:start + len(data)] = data
        self.write_file(name, bytes(content))

    def files(self):
        return sorted(n for n in os.listdir(self.dir) if n.startswith("_db"))

    def test_schedules_are_rescued_from_a_damaged_file(self):
        self.boot_configured()
        for rt in (100, 200, 300, 400):
            self.add(rt, "1" * 64)
        self.db("deleteOneRecord", id=2)
        self.wait(lambda: len(self.schedules()) == 3)
        self.power_off()
        self.damage("_db_schedules.db", 0, b"\xff" * 96)               # the header
        self.damage("_db_schedules.db", 96 + 2 * 75 + 20, b"\xff" * 4)  # and the third record
        self.boot()
        self.assertEqual([s["rt"] for s in self.schedules()], [100, 400])
        self.assertEqual(self.files(), ["_db_schedules.db"])
        self.add(500, "1")
        self.power_off()
        with open(os.path.join(self.dir, "_db_schedules.db"), "r+b") as f:
            f.truncate(96 + 75 + 10)
        self.boot()
        self.assertEqual([s["rt"] for s in self.schedules()], [100])

    def test_rescue_interrupted_by_a_power_cut(self):
        self.boot_configured()
        self.add(100, "1")
        self.power_off()
        os.rename(os.path.join(self.dir, "_db_schedules.db"), os.path.join(self.dir, "_db_schedules.bad"))
        self.boot()
        self.assertEqual([s["rt"] for s in self.schedules()], [100])
        self.assertEqual(self.files(), ["_db_schedules.db"])

    def test_deleted_schedules_do_not_come_back_when_rescuing(self):
        self.boot_configured()
        for rt in (100, 200):
            self.add(rt, "1")
        self.assertEqual(self.db("deleteAll"), (200, "true"))
        self.wait(lambda: self.schedules() == [])
        self.add(300, "1")
        self.power_off()
        self.damage("_db_schedules.db", 0, b"\xff" * 96)
        self.boot()
        self.assertEqual([s["rt"] for s in self.schedules()], [300])

    def test_unusable_schedule_file_does_not_stop_startup(self):
        os.mkdir(os.path.join(self.dir, "_db_schedules.new"))  # cannot be opened as a file
        self.boot_configured()
        self.assertEqual(self.command("set_on", value="1"), (200, "true"))
        self.assertEqual(self.outputs(), "10000000")
        self.assertEqual(self.db("selectAll")[0], 503)
        self.assertEqual(self.db("deleteAll")[0], 503)
        self.assertFalse(self.status()["storage_ok"])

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
                        self.sim(skip=1000)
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
        self.clock("07:00:00")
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

    def test_chip_id_tells_devices_apart(self):
        self.boot_configured()
        connection = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
        connection.request("GET", "/config")  # needs no access password
        response = connection.getresponse()
        self.assertEqual((response.status, response.read().decode()), (200, "1"))
        self.assertEqual(response.getheader("X-Chip-Id"), "123456")
        connection.close()
        self.assertEqual(self.status()["chip_id"], 123456)

        this, other = {"X-Access-Key": KEY, "X-Chip-Id": "123456"}, {"X-Access-Key": KEY, "X-Chip-Id": "654321"}
        self.assertEqual(self.request("/command", {"action": "set_on", "value": 1}, "POST", this), (200, "true"))
        for path, args in (("/command", {"action": "set_on", "value": 2}), ("/db", {"action": "deleteAll"}),
                           ("/command", {"action": "get_status"})):
            self.assertEqual(self.request(path, args, "POST", other)[0], 412, path)
            # Refused as another device before the password is checked: the app then looks for its own.
            self.assertEqual(self.request(path, args, "POST", {"X-Chip-Id": "654321"})[0], 412, path)
        self.assertEqual(self.outputs(), "10000000")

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
        self.assertIs(self.status()["modules"], True)  # setup asks how many

    def test_setup_page_is_served(self):
        self.boot()
        self.assertEqual(self.request("/nothing")[0], 404)
        for path, expected in (("/", b'id="root"'), ("/app.js", b"configsave"), ("/app.js", b"set_datetime"),
                               ("/index.css", b"@font-face")):
            connection = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
            connection.request("GET", path)
            response = connection.getresponse()
            self.assertEqual((response.status, response.getheader("Content-Encoding")), (200, "gzip"), path)
            self.assertIn(expected, gzip.decompress(response.read()))
            connection.close()

    def test_networks_in_reach_are_listed_for_setup(self):
        self.boot()
        self.assertEqual(self.sim()["scans"], 0)
        self.sim(scan_fails=1)
        self.assertEqual(self.request("/networks")[0], 202)
        self.wait(lambda: self.sim()["scans"] >= 1)
        self.sim(scan_fails=0)
        self.wait(lambda: self.request("/networks")[0] == 200)
        expected = [{"name": "Router", "open": False}, {"name": 'مودم "خانه"', "open": False},
                    {"name": "Cafe", "open": True}, {"name": "Neighbour", "open": False}]
        self.assertEqual(json.loads(self.request("/networks")[1]), expected)
        scans = self.sim()["scans"]
        self.assertEqual(self.request("/networks", {"refresh": 1})[0], 202)
        self.wait(lambda: self.request("/networks")[0] == 200)
        self.assertEqual(self.sim()["scans"], scans + 1)
        self.assertEqual(self.request("/networks", headers={"Origin": "http://evil.com"})[0], 403)

    def test_networks_are_not_listed_once_set_up(self):
        self.boot_configured()
        self.assertEqual(self.call("/networks")[0], 403)
        self.assertEqual(self.sim()["scans"], 0)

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

    def test_damaged_settings_are_restored_from_the_backup(self):
        path = os.path.join(self.dir, "_system_config.txt")
        self.boot()
        self.assertEqual(self.configure(**{**SETUP, "cmp": "2", "wnm": "Router", "wnp": "password2"}), (200, "true"))
        self.wait(lambda: self.restarts() == 1)
        for content in (None, "", "{", "null", '{"anm":"x"}'):
            self.power_off()
            if content is None:
                os.remove(path)
            else:
                self.write_config(content)
            self.boot()
            state = self.sim()
            self.assertEqual((state["ap"], state["ap_password"], state["sta"]), ("Home", "password1", "Router"), content)
            self.assertEqual(self.request("/command?action=get_status")[0], 401)
            self.assertEqual(self.status()["count"], 16)
            with open(path) as f:
                self.assertEqual(json.load(f)["anm"], "Home")  # repaired

    def test_settings_saved_by_older_firmware_are_backed_up(self):
        self.boot_configured()
        self.power_off()
        os.remove(os.path.join(self.dir, "_system_config.txt"))
        self.boot()
        self.assertEqual(self.sim()["ap"], "Home")

    def test_settings_file_wins_over_an_older_backup(self):
        self.boot_configured()
        self.power_off()
        self.boot_configured(anm="Newer")
        self.assertEqual(self.sim()["ap"], "Newer")
        self.power_off()
        os.remove(os.path.join(self.dir, "_system_config.txt"))
        self.boot()
        self.assertEqual(self.sim()["ap"], "Newer")

    def test_damaged_backup_is_ignored(self):
        self.boot_configured()
        self.power_off()
        self.damage("eeprom", 10, b"x")
        os.remove(os.path.join(self.dir, "_system_config.txt"))
        self.boot()
        self.assertEqual(self.request("/config"), (200, "0"))

    def test_file_system_that_fails_is_not_erased(self):
        self.boot_configured()
        self.add(700, "1")
        self.power_off()
        self.write_file("unmountable", b"")
        self.boot()
        self.assertEqual(self.sim()["ap"], "Home")  # thanks to the backup
        self.assertFalse(self.status()["storage_ok"])
        self.assertEqual(self.command("set_on", value=1), (200, "true"))
        self.assertEqual(self.outputs(), "10000000")
        self.assertEqual(self.db("selectAll")[0], 503)
        self.power_off()
        os.remove(os.path.join(self.dir, "unmountable"))  # it was only temporary
        self.boot()
        self.assertEqual([s["rt"] for s in self.schedules()], [700])

    def test_new_device_formats_its_file_system(self):
        self.write_file("unmountable", b"")
        self.boot()
        self.assertEqual(self.configure(**SETUP), (200, "true"))
        self.wait(lambda: self.restarts() == 1)
        self.assertTrue(self.status()["storage_ok"])

    def test_factory_reset_repairs_the_file_system(self):
        self.boot_configured()
        self.power_off()
        self.write_file("unmountable", b"")
        self.boot()
        self.factory_reset()
        self.assertEqual(self.request("/config"), (200, "0"))
        self.assertEqual(self.configure(**SETUP), (200, "true"))
        self.wait(lambda: self.restarts() == 2)
        self.assertTrue(self.status()["storage_ok"])

    def test_power_loss_while_saving(self):
        self.write_config(SETUP)
        os.rename(os.path.join(self.dir, "_system_config.txt"), os.path.join(self.dir, "_system_config.new"))
        self.boot()
        self.assertEqual(self.sim()["ap"], "Home")

    # -- updates

    @staticmethod
    def openssl(*args, data=None):
        return subprocess.run(["openssl", *args], input=data, capture_output=True, check=True).stdout

    def firmware(self, build=0x1234ABCD):
        """Something that looks enough like a firmware file."""
        data = bytearray(b"\xe9" + os.urandom(299999))
        struct.pack_into("<I", data, 4116, build)
        key = self.openssl("rsa", "-in", SIGNING_KEY, "-pubout").strip()
        data[10000:10000 + len(key)] = key
        return bytes(data)

    def sign(self, firmware, board="standard", key=None):
        prefix = b"smart-switch " + board.encode() + b"\n"
        signature = self.openssl("dgst", "-sha256", "-sign", key or SIGNING_KEY, data=prefix + firmware)
        return firmware + signature + struct.pack("<I", len(signature))

    def send_update(self, data, key=KEY, length=None):
        connection = http.client.HTTPConnection("127.0.0.1", self.port, timeout=20)
        connection.putrequest("POST", "/update")
        connection.putheader("Content-Type", "application/octet-stream")
        connection.putheader("Content-Length", str(len(data) if length is None else length))
        connection.putheader("X-Access-Key", key)
        connection.endheaders()
        connection.send(data)
        if length is not None and length > len(data):
            connection.close()
            return None
        response = connection.getresponse()
        result = response.status, response.read().decode()
        connection.close()
        return result

    def update_status(self):
        return json.loads(self.call("/update")[1])

    def ota(self, firmware, board="standard", key=KEY):
        path = os.path.join(self.dir, "firmware.bin")
        self.write_file("firmware.bin", firmware)
        result = subprocess.run([sys.executable, OTA, "upload", "127.0.0.1:%d" % self.port, board, path],
                                env=dict(os.environ, SMART_SWITCH_KEY=key), capture_output=True, text=True, timeout=120)
        return result.returncode, result.stdout + result.stderr

    def assert_update_refused(self, data, error):
        self.assertEqual(self.send_update(data), (202, "true"))
        self.assertTrue(self.update_status()["updating"])
        self.wait(lambda: not self.update_status()["updating"])
        status = self.update_status()
        self.assertEqual((status["build"], status["error"]), ("00000001", error))
        self.assertEqual(self.restarts(), 0)

    def test_update_keeps_settings_and_schedules(self):
        self.boot_configured(cmp=2)
        self.add(700, "101")
        self.assertEqual(self.update_status(), {"board": "standard", "build": "00000001", "updating": False, "error": ""})
        code, output = self.ota(self.firmware())
        self.assertEqual(code, 0, output)
        self.assertIn("running the new firmware", output)
        self.assertEqual((self.restarts(), self.update_status()["build"]), (1, "1234abcd"))
        self.assertEqual(self.status()["count"], 16)
        self.assertEqual([s["rl"] for s in self.schedules()], ["101"])

    def test_update_to_the_same_firmware_does_nothing(self):
        self.boot_configured()
        code, output = self.ota(self.firmware(build=1))
        self.assertEqual((code, self.restarts()), (0, 0), output)
        self.assertIn("already runs", output)

    def test_updates_must_be_signed_for_this_device(self):
        self.boot_configured()
        good = self.firmware()
        other_key = os.path.join(self.dir, "other.pem")
        self.write_file("other.pem", self.openssl("genrsa", "2048"))
        signed = self.sign(good)
        altered = bytearray(signed)
        altered[150000] ^= 1
        for data in (good,                                         # not signed
                     bytes(altered),                               # changed after signing
                     self.sign(good, key=other_key),               # signed by someone else
                     self.sign(good, board="black"),               # for another board
                     good + b"\0" * 256 + struct.pack("<I", 256),  # empty signature
                     good + struct.pack("<I", 0),
                     good + struct.pack("<I", 0xFFFFFFFF),
                     signed[:-260] + b"\0" * 4 + signed[-260:],     # extended
                     b"x"):
            self.assert_update_refused(data, "Signature verification failed")
        self.assert_update_refused(self.sign(b"\0" + good[1:]), "Magic byte is wrong, not 0xE9")
        # and it still takes a good one
        self.assertEqual(self.send_update(signed), (202, "true"))
        self.wait(lambda: self.restarts() == 1)

    def test_update_needs_the_access_password(self):
        self.boot_configured()
        signed = self.sign(self.firmware())
        for key in ("", "wrong-key-99"):
            self.assertEqual(self.send_update(signed, key)[0], 401)
            self.assertEqual(self.request("/update", headers={"X-Access-Key": key})[0], 401)
        self.assertFalse(self.update_status()["updating"])
        time.sleep(1)
        self.assertEqual(self.restarts(), 0)

    def assert_updates_are_off(self):
        for key in ("", KEY):
            self.assertEqual(self.send_update(self.sign(self.firmware()), key)[0], 403)
            self.assertEqual(self.request("/update", headers={"X-Access-Key": key})[0], 403)
        time.sleep(1)
        self.assertEqual(self.restarts(), 0)

    def test_open_device_cannot_be_updated(self):
        self.boot_configured(acp="")
        self.assert_updates_are_off()

    def test_device_not_set_up_cannot_be_updated(self):
        self.boot()
        self.assert_updates_are_off()

    def test_interrupted_update_can_be_repeated(self):
        self.boot_configured()
        signed = self.sign(self.firmware())
        self.send_update(signed[:100000], length=len(signed))
        self.wait(lambda: self.update_status()["error"] == "Upload interrupted")
        self.assertFalse(self.update_status()["updating"])
        self.assertEqual(self.command("set_on", value="1"), (200, "true"))
        self.assertEqual(self.send_update(signed), (202, "true"))
        self.wait(lambda: self.restarts() == 1)
        self.assertEqual(self.update_status()["build"], "1234abcd")

    def test_bad_uploads_are_refused(self):
        self.boot_configured()
        self.assertEqual(self.send_update(b""), (400, "400: No firmware received"))
        self.assertEqual(self.send_update(b"\xe9" * 1600000), (400, "400: Not Enough Space"))
        self.assertEqual(self.request("/update", {"a": "b"}, "POST", {"X-Access-Key": KEY})[0], 400)
        self.assertFalse(self.update_status()["updating"])
        self.assertEqual(self.ota(self.firmware())[0], 0)

    def test_only_one_update_at_a_time(self):
        self.boot_configured()
        signed = self.sign(self.firmware())
        self.assertEqual(self.send_update(signed), (202, "true"))
        self.assertEqual(self.send_update(signed), (503, "503: Already updating"))
        self.wait(lambda: self.restarts() == 1)

    def test_upload_script_explains_problems_without_sending(self):
        self.boot_configured()
        good = self.firmware()
        for args, expected in (({"firmware": good, "board": "black"}, "the device is a standard one"),
                               ({"firmware": good, "key": "wrong-key-99"}, "Wrong access password"),
                               ({"firmware": b"x" * 5000}, "not a firmware file"),
                               ({"firmware": b"\xe9" * 5000}, "another signing key")):
            code, output = self.ota(**args)
            self.assertEqual(code, 1, output)
            self.assertIn(expected, output)
            self.assertNotIn("Sending", output)
            self.assertNotIn("Traceback", output)
        self.power_off()
        code, output = self.ota(good)
        self.assertEqual(code, 1)
        self.assertIn("Cannot reach a device", output)
        self.boot()

    # -- large requests

    def test_large_requests_are_refused(self):
        self.boot_configured()
        big = {"action": "set_on", "value": "1", "key": KEY, "x": "y" * 500000}
        for path in ("/command", "/db", "/configsave", "/update", "/nothing"):
            self.assertEqual(self.request(path, big, "POST")[0], 413, path)
        self.assertEqual(self.outputs(), "00000000")
        self.assertEqual(self.request("/command", {**big, "x": "y" * 3000}, "POST"), (200, "true"))

    # -- button

    def factory_reset(self):
        before = self.restarts()
        self.press(11)
        self.press(2)
        self.wait(lambda: self.restarts() == before + 1)

    def test_pressing_restarts_and_keeps_settings(self):
        self.boot_configured()
        self.restart()
        self.assertEqual(self.request("/config"), (200, "1"))

    def test_brief_presses_are_ignored(self):
        self.boot_configured()
        self.command("set_on", value=1)
        for _ in range(5):
            self.sim(button=1); time.sleep(0.2); self.sim(button=0); time.sleep(0.1)
        self.assertEqual((self.restarts(), self.outputs()), (0, "10000000"))

    def test_pressing_twice_erases_settings_and_schedules(self):
        self.boot_configured()
        self.add(700, "1")
        self.command("set_on", value=1)
        self.outputs()
        self.factory_reset()
        self.assertEqual(self.request("/config"), (200, "0"))
        self.assertEqual(self.request("/db?action=countRecords"), (200, "0"))
        self.assertEqual(self.outputs(), "00000000")
        self.power_off()
        self.boot()
        self.assertEqual(self.request("/config"), (200, "0"))  # not even from the backup

    def test_stuck_button_erases_nothing(self):
        self.boot_configured()
        self.add(700, "1")
        for seconds in (11, 45, 300):
            self.press(seconds)
            self.sim(skip=11000)  # no second press in time
            time.sleep(0.1)
        self.assertEqual((self.restarts(), self.request("/config")), (0, (200, "1")))
        self.restart()
        self.assertEqual((self.request("/config"), len(self.schedules())), ((200, "1"), 1))


@unittest.skipUnless(PANEL_SIM, "set SIM_PANEL to a simulator built with -DTOUCH_PANEL=1")
class TouchPanelTest(Device):
    """The standard build: 4 relays, and a white and a blue LED in each touch pad.
    Outputs in chain order: unused, relay 4 twice, relay 3 twice, relay 2 twice, relay 1,
    then white and blue for each pad."""
    program = PANEL_SIM

    def test_four_relays_whatever_the_module_setting(self):
        self.boot_configured(cmp=4)  # 32 relays on other boards
        self.assertEqual((self.status()["count"], self.status()["relays"]), (4, "0000"))
        self.assertIs(self.status()["modules"], False)  # so setup does not ask
        self.assertEqual(self.command("set_on", value="5")[0], 400)
        self.assertEqual(self.outputs(64), "00000000" "10101010" + "0" * 48)  # every pad white

    def test_pads_show_their_relays(self):
        self.boot_configured()
        self.command("set_on", value="2")
        self.assertEqual(self.outputs(16), "00000110" "10011010")
        self.command("set_on", value="all")
        self.assertEqual(self.outputs(16), "01111111" "01010101")
        self.command("set_off", value="1")
        self.assertEqual(self.outputs(16), "01111110" "10010101")
        self.assertEqual(self.status()["relays"], "0111")

    def touch(self, pin, seconds=0.15):
        """Touches the pad whose touch chip output is on `pin`."""
        self.sim(pin=pin, level=0)
        time.sleep(seconds)
        self.sim(pin=pin, level=1)
        time.sleep(0.1)

    def test_touching_a_pad_switches_its_relay(self):
        self.boot_configured()
        self.touch(5)  # pad 1
        self.assertEqual(self.outputs(16), "00000001" "01101010")
        self.touch(4, seconds=1)  # pad 3, held: still one touch
        self.assertEqual(self.outputs(16), "00011001" "01100110")
        self.touch(5)
        self.assertEqual(self.outputs(16), "00011000" "10100110")
        self.assertEqual(self.status()["relays"], "0010")
        self.touch(2)  # pad 2
        self.touch(0)  # pad 4
        self.assertEqual(self.outputs(16), "01111110" "10010101")
        self.assertEqual(self.status()["relays"], "0111")

    def test_pads_stay_as_they_are_through_a_restart(self):
        self.boot_configured()
        self.command("set_on", value="3")
        before = self.outputs(64)
        self.restart()
        state = self.sim()
        self.assertEqual((state["outputs"], state["switched"]), (before, 0))


if __name__ == "__main__":
    unittest.main()
