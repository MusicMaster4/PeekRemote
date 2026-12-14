from __future__ import annotations

import asyncio
import json
import os
import unittest
from unittest.mock import AsyncMock, Mock, call, patch


# app.config validates the PIN while importing settings. Keep tests independent
# from a developer's local .env file.
os.environ.setdefault("APP_PIN", "749281")
os.environ.setdefault("QR_OPEN_BROWSER", "false")

from pydantic import ValidationError
from PIL import Image

from app import devices, live, main, remote_input, screenshot


class InputPayloadTests(unittest.TestCase):
    def test_large_text_is_accepted(self) -> None:
        text = "line with emoji 😀\n" * 10_000
        payload = main.InputRequest(action="text", text=text)
        self.assertEqual(payload.text, text)
        self.assertGreater(len(text), 2_000)

    def test_text_limit_is_still_bounded(self) -> None:
        with self.assertRaises(ValidationError):
            main.InputRequest(action="text", text="x" * (main.MAX_INPUT_TEXT_CHARS + 1))

    def test_live_capture_options_can_be_tuned_per_phone(self) -> None:
        options = main._capture_options("live", 2, quality=40, max_width=854)
        self.assertEqual(options[1:], (40, 854, 2))

    def test_input_screenshot_accepts_live_quality(self) -> None:
        payload = main.InputRequest(action="click", x=10, y=20, quality=58, max_width=1920)
        self.assertEqual(payload.quality, 58)
        self.assertEqual(payload.max_width, 1920)

    def test_resized_capture_keeps_native_monitor_dimensions(self) -> None:
        monitor = screenshot.Monitor(id=2, left=1920, top=0, width=1920, height=1080)
        image = Image.new("RGB", (monitor.width, monitor.height))

        with patch.object(screenshot, "_grab_image", return_value=(image, monitor)):
            shot = screenshot.capture_screen(max_width=960, monitor_id=monitor.id)

        self.assertEqual((shot.width, shot.height), (960, 540))
        self.assertEqual((shot.monitor_width, shot.monitor_height), (1920, 1080))
        headers = main._screenshot_headers(shot)
        self.assertEqual(headers["X-Screenshot-Monitor-Width"], "1920")
        self.assertEqual(headers["X-Screenshot-Monitor-Height"], "1080")


@unittest.skipUnless(os.name == "nt", "Windows SendInput batching is Windows-only")
class WindowsInputTests(unittest.TestCase):
    def test_native_left_flags(self) -> None:
        with patch.object(remote_input, "_win_mouse_event") as send:
            remote_input.set_left_button(True)
            remote_input.set_left_button(False)
            self.assertEqual(send.call_args_list, [
                call(remote_input._MOUSEEVENTF_LEFTDOWN), call(remote_input._MOUSEEVENTF_LEFTUP),
            ])

    def test_unicode_text_is_batched_without_losing_surrogates(self) -> None:
        batches = []

        def remember(inputs):
            batches.append(inputs)

        # 129 ASCII units plus two UTF-16 surrogate units for the emoji.
        text = ("a" * 129) + "😀"
        with patch.object(remote_input, "_send_inputs", side_effect=remember), patch.object(
            remote_input.time, "sleep"
        ):
            remote_input._win_type_text(text)

        self.assertEqual([len(batch) for batch in batches], [256, 6])
        units = [
            event.union.ki.wScan
            for batch in batches
            for index, event in enumerate(batch)
            if index % 2 == 0
        ]
        expected = [
            int.from_bytes(text.encode("utf-16-le")[i : i + 2], "little")
            for i in range(0, len(text.encode("utf-16-le")), 2)
        ]
        self.assertEqual(units, expected)


class TouchpadHoldTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self) -> None:
        self.socket = Mock(headers={"authorization": "Bearer fixture"})
        self.socket.accept = AsyncMock()
        self.socket.send_text = AsyncMock()
        self.socket.send_bytes = AsyncMock()
        self.events = Mock()
        for target, attr, value in (
            (main, "_current_session", lambda _: object()),
            (main, "_left_hold", main._LeftHold()),
            (main, "input_lock", asyncio.Lock()),
            (main, "capture_lock", asyncio.Lock()),
            (main, "_monitor_xy", lambda x, y, monitor: (x + 1920, y)),
            (live.LiveEncoder, "capture", lambda *_: None),
            (remote_input, "set_left_button", self.events.button),
            (remote_input, "move", self.events.move),
        ):
            self.enterContext(patch.object(target, attr, value))

    async def stream(self, *commands) -> None:
        self.socket.receive_text = AsyncMock(side_effect=[
            *(json.dumps(command) for command in commands),
            main.WebSocketDisconnect(),
        ])
        await main.live_screen(self.socket, monitor=2, level=2, fps=24, proto=2)
        self.assertIsNone(main._left_hold.owner)

    async def test_hold_moves_before_release_without_extra_click(self) -> None:
        await self.stream(
            {"t": "in", "id": 1, "action": "mouse_down", "x": 10, "y": 20},
            {"t": "hold_alive"},
            {"t": "in", "action": "move", "x": 30, "y": 40},
            {"t": "in", "action": "mouse_up"},
            {"t": "in", "action": "mouse_up"},
        )
        self.assertEqual(self.events.mock_calls, [
            call.move(1930, 20), call.button(True), call.move(1950, 40), call.button(False)
        ])
        self.assertEqual(json.loads(self.socket.send_text.await_args.args[0]), {"t": "in_ok", "id": 1})

    async def test_disconnect_releases_held_button(self) -> None:
        await self.stream({"t": "in", "action": "mouse_down", "x": 5, "y": 6})
        self.assertEqual(self.events.button.call_args_list, [call(True), call(False)])

    async def test_only_owner_can_drag_or_release_and_lease_expires(self) -> None:
        hold = main._left_hold
        move = main.InputRequest(action="move", x=8, y=9)
        await hold.press(self.socket, move)
        other = Mock()
        hold.release(other)
        with self.assertRaises(ValueError):
            await main._run_input(move, other)
        with self.assertRaises(ValueError):
            await hold.press(other, move)
        self.assertIs(hold.owner, self.socket)
        first = hold.timer
        with patch.object(main, "HOLD_TIMEOUT_SECONDS", 0.02):
            hold.renew(self.socket)
        self.assertTrue(first.cancelled())
        await asyncio.sleep(0.08)
        self.assertIsNone(hold.owner)
        self.assertEqual(self.events.button.call_args_list, [call(True), call(False)])

    async def test_monitor_switch_releases_before_subsequent_input(self) -> None:
        await self.stream(
            {"t": "in", "action": "mouse_down", "x": 10, "y": 20},
            {"t": "cfg", "monitor": 1},
            {"t": "in", "action": "mouse_down", "x": 11, "y": 21},
        )
        self.assertEqual(self.events.button.call_args_list, [call(True), call(False)] * 2)

    def test_stateless_http_cannot_start_a_hold(self) -> None:
        with self.assertRaises(ValidationError):
            main.InputRequest(action="mouse_down", x=8, y=9)


class LiveProtocolV2Tests(unittest.TestCase):
    def test_multi_rect_dirty_encoding_isolates_two_corners(self) -> None:
        monitor = screenshot.Monitor(id=1, left=0, top=0, width=1280, height=720)
        img1 = Image.new("RGB", (1280, 720), (20, 20, 24))
        img2 = img1.copy()
        img2.paste(Image.new("RGB", (64, 48), (240, 40, 40)), (16, 16))
        img2.paste(Image.new("RGB", (64, 48), (40, 240, 40)), (1184, 640))

        enc = live.LiveEncoder(proto=2)
        with patch.object(live, "grab_raw", return_value=(None, img1, img1.size, monitor)):
            first = enc.capture(1, (1280, 50))
        self.assertIsNotNone(first)
        wire1, seq1, crisp1 = first
        magic, ver, flags, count, seq, w, h, mw, mh, mid, q = live.HEADER_V2.unpack_from(wire1, 0)
        self.assertEqual((magic, ver, count, seq, w, h, mw, mh, mid), (live.MAGIC_V2, 2, 1, seq1, 1280, 720, 1280, 720, 1))
        self.assertTrue(flags & live.FLAG_FULL)
        self.assertFalse(crisp1)

        with patch.object(live, "grab_raw", return_value=(None, img2, img2.size, monitor)):
            second = enc.capture(1, (1280, 50))
        self.assertIsNotNone(second)
        wire2, seq2, _ = second
        magic, ver, flags, count, seq, w, h, mw, mh, mid, q = live.HEADER_V2.unpack_from(wire2, 0)
        self.assertEqual((magic, ver, seq), (live.MAGIC_V2, 2, seq2))
        self.assertFalse(flags & live.FLAG_FULL)
        self.assertEqual(count, 2)
        # Multi-rect payload must be tiny compared to a full frame
        self.assertLess(len(wire2), 8000)

        # Identical frame should produce None
        with patch.object(live, "grab_raw", return_value=(None, img2, img2.size, monitor)):
            third = enc.capture(1, (1280, 50))
        self.assertIsNone(third)

    def test_raw_identical_short_circuit_and_crisp_settle(self) -> None:
        monitor = screenshot.Monitor(id=1, left=0, top=0, width=640, height=360)
        raw = bytes([16, 20, 24, 255] * (640 * 360))
        enc = live.LiveEncoder(proto=2)
        with patch.object(live, "grab_raw", return_value=(raw, None, (640, 360), monitor)):
            first = enc.capture(1, (640, 36))
            self.assertIsNotNone(first)
            # Immediate unchanged frame returns None
            self.assertIsNone(enc.capture(1, (640, 36)))
            # After settle window elapses, crisp refinement frame is emitted once
            enc.last_motion_at -= (live.CRISP_SETTLE_SECONDS + 0.05)
            crisp = enc.capture(1, (640, 36))
            self.assertIsNotNone(crisp)
            wire, _, is_crisp = crisp
            self.assertTrue(is_crisp)
            flags = live.HEADER_V2.unpack_from(wire, 0)[2]
            self.assertTrue(flags & live.FLAG_CRISP)
            # Afterwards stays completely idle (None)
            self.assertIsNone(enc.capture(1, (640, 36)))

    def test_adaptive_quality_responds_to_slow_and_fast_links(self) -> None:
        aq = live.AdaptiveQuality(level=3)
        aq.feedback(0.65, 24000)
        self.assertEqual(aq.level, 1)
        self.assertEqual(aq.max_in_flight(), 1)
        for _ in range(8):
            aq.feedback(0.04, 18000)
        self.assertGreater(aq.level, 1)
        self.assertGreaterEqual(aq.max_in_flight(), 2)

    def test_device_token_issue_lookup_and_revocation(self) -> None:
        import tempfile
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp:
            old_dir = main.settings.app_data_dir
            old_cache = devices._CACHE
            try:
                main.settings.app_data_dir = Path(tmp)
                devices._CACHE = None
                token, record = devices.issue_device_token(
                    "dev_test_1234", "PeekRemoteAndroid/1.0", "100.64.0.5", "Pixel 9"
                )
                self.assertTrue(token.startswith("pkd_"))
                self.assertEqual(record["name"], "Pixel 9")
                # Token hash is never leaked in public listing
                listed = devices.list_devices()
                self.assertEqual(len(listed), 1)
                self.assertNotIn("token_hash", listed[0])
                found = devices.find_device_by_token(token)
                self.assertIsNotNone(found)
                self.assertEqual(found["id"], "dev_test_1234")
                self.assertTrue(devices.delete_device("dev_test_1234"))
                self.assertIsNone(devices.find_device_by_token(token))
            finally:
                main.settings.app_data_dir = old_dir
                devices._CACHE = old_cache


if __name__ == "__main__":
    unittest.main()
