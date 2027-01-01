import datetime as dt
import importlib.util
import json
import os
import tempfile
import unittest
from importlib.machinery import SourceFileLoader
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "bin" / "listen"
listen = SourceFileLoader("temporary_admission_cli", str(SCRIPT)).load_module()


class ListenCliTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.old_dir = os.environ.get("TEMPORARY_ADMISSION_STATE_DIR")
        self.old_root = os.environ.get("MINECRAFT_SERVER_ROOT")
        self.root = Path(self.temp.name) / "server"
        self.root.mkdir()
        os.environ["MINECRAFT_SERVER_ROOT"] = str(self.root)
        os.environ.pop("TEMPORARY_ADMISSION_STATE_DIR", None)
        self.write_config()
        (self.root / "server.properties").write_text(
            "online-mode=true\nwhite-list=true\nenable-rcon=false\n",
            encoding="utf-8",
        )
        self.now = dt.datetime(2027, 1, 1, tzinfo=dt.timezone.utc)

    def write_config(self, **updates):
        config = {
            "server_id": "public-test-server",
            "server_root": ".",
            "enabled": True,
        }
        config.update(updates)
        (self.root / "listen-server.json").write_text(json.dumps(config), encoding="utf-8")

    def tearDown(self):
        if self.old_dir is None:
            os.environ.pop("TEMPORARY_ADMISSION_STATE_DIR", None)
        else:
            os.environ["TEMPORARY_ADMISSION_STATE_DIR"] = self.old_dir
        if self.old_root is None:
            os.environ.pop("MINECRAFT_SERVER_ROOT", None)
        else:
            os.environ["MINECRAFT_SERVER_ROOT"] = self.old_root
        self.temp.cleanup()

    def test_defaults_to_instance_local_private_state(self):
        state = listen.start_session(1, 30, self.now)
        self.assertEqual(state["requested_count"], 1)
        self.assertEqual(state["target_server"], "public-test-server")
        self.assertEqual(Path(state["server_root"]), self.root.resolve())
        self.assertEqual(listen.parse_time(state["deadline"]) - self.now, dt.timedelta(seconds=30))
        _, session_path, _, _ = listen.paths()
        self.assertEqual(session_path, self.root / ".temporary-admission" / "session.json")
        self.assertEqual(session_path.stat().st_mode & 0o777, 0o600)
        self.assertEqual(session_path.parent.stat().st_mode & 0o777, 0o700)
        listen.stop_session()

    def test_custom_state_dir_environment_override(self):
        expected = Path(self.temp.name) / "external-state"
        os.environ["TEMPORARY_ADMISSION_STATE_DIR"] = str(expected)
        self.assertEqual(listen.resolve_state_dir(), expected.resolve())

    def test_relative_state_dir_environment_override(self):
        os.environ["TEMPORARY_ADMISSION_STATE_DIR"] = "private-state"
        self.assertEqual(listen.resolve_state_dir(), self.root / "private-state")

    def test_custom_values(self):
        state = listen.start_session(3, 60, self.now)
        self.assertEqual(state["requested_count"], 3)
        self.assertEqual(listen.parse_time(state["deadline"]) - self.now, dt.timedelta(seconds=60))
        listen.stop_session()

    def test_bounds(self):
        for count, duration in [(0, 30), (51, 30), (1, 0), (1, 3601)]:
            with self.subTest(count=count, duration=duration):
                with self.assertRaises(ValueError):
                    listen.start_session(count, duration, self.now)

    def test_disabled_config_rejects_start(self):
        self.write_config(enabled=False)
        with self.assertRaisesRegex(ValueError, "admission is disabled"):
            listen.start_session(1, 30, self.now)

    def test_server_root_mismatch_rejects_start(self):
        self.write_config(server_root="/some/other/server")
        with self.assertRaisesRegex(ValueError, "server_root does not match"):
            listen.start_session(1, 30, self.now)

    def test_invalid_server_identity_rejects_start(self):
        self.write_config(server_id="../escape")
        with self.assertRaisesRegex(ValueError, "server_id"):
            listen.start_session(1, 30, self.now)

    def test_security_properties_are_required(self):
        (self.root / "server.properties").write_text(
            "online-mode=false\nwhite-list=true\n", encoding="utf-8"
        )
        with self.assertRaisesRegex(ValueError, "online-mode=true"):
            listen.start_session(1, 30, self.now)

    def test_no_overlapping_window(self):
        listen.start_session(1, 30, self.now)
        with self.assertRaises(RuntimeError):
            listen.start_session(2, 60, self.now + dt.timedelta(seconds=1))
        listen.stop_session()

    def test_manual_stop_and_record(self):
        listen.start_session(1, 30, self.now)
        self.assertTrue(listen.stop_session())
        state = listen.status()
        self.assertEqual(state["status"], "closed")
        self.assertEqual(state["close_reason"], "manual_stop")
        _, _, records_path, _ = listen.paths()
        self.assertIn('"reason":"manual_stop"', records_path.read_text())

    def test_timeout(self):
        state = listen.start_session(1, 30, self.now)
        state = listen.refresh_or_close_stale(
            state, listen.paths()[1], listen.paths()[2],
            self.now + dt.timedelta(seconds=31),
        )
        self.assertEqual(state["close_reason"], "timeout")

    def test_stale_worker_fails_closed(self):
        state = listen.start_session(1, 30, self.now)
        state = listen.refresh_or_close_stale(
            state, listen.paths()[1], listen.paths()[2],
            self.now + dt.timedelta(seconds=7),
        )
        self.assertEqual(state["close_reason"], "timer_worker_lost")

    def test_corrupt_timer_fails_closed(self):
        state = listen.start_session(1, 30, self.now)
        state["deadline"] = "invalid"
        state = listen.refresh_or_close_stale(
            state, listen.paths()[1], listen.paths()[2],
            self.now + dt.timedelta(seconds=1),
        )
        self.assertEqual(state["close_reason"], "invalid_timer_state")

    def test_instance_state_isolation(self):
        first_state = listen.start_session(1, 30, self.now)
        first_dir = listen.resolve_state_dir()
        other_root = Path(self.temp.name) / "other-server"
        other_root.mkdir()
        (other_root / "listen-server.json").write_text(
            json.dumps({"server_id": "other-server", "server_root": ".", "enabled": True}),
            encoding="utf-8",
        )
        (other_root / "server.properties").write_text(
            "online-mode=true\nwhite-list=true\n", encoding="utf-8"
        )
        os.environ["MINECRAFT_SERVER_ROOT"] = str(other_root)
        second_state = listen.start_session(1, 30, self.now)
        self.assertNotEqual(first_state["session_id"], second_state["session_id"])
        self.assertNotEqual(first_dir, listen.resolve_state_dir())
        listen.stop_session()
        os.environ["MINECRAFT_SERVER_ROOT"] = str(self.root)
        listen.stop_session()


if __name__ == "__main__":
    unittest.main(verbosity=2)
