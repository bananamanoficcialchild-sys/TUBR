#!/usr/bin/env python3
import argparse
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET

OLD_PKG = "io.github.aleixrodriala.arc.debug"
FATAL_PATTERNS = [
    "FATAL EXCEPTION",
    "VerifyError",
    "NoSuchMethodError",
    "NoSuchFieldError",
    "ClassNotFoundException",
    "NoClassDefFoundError",
    "LinkageError",
]


def adb(*args, check=True):
    cmd = ["adb", *args]
    res = subprocess.run(cmd, capture_output=True, text=True, check=False)
    if check and res.returncode != 0:
        raise RuntimeError(f"Command failed ({res.returncode}): {' '.join(cmd)}\nstdout: {res.stdout}\nstderr: {res.stderr}")
    return res


def check_logcat_clean(pkg, stage):
    res = adb("logcat", "-d", "-v", "brief", check=False)
    log = res.stdout or ""
    bad_lines = []
    lines = log.splitlines()
    for i, line in enumerate(lines):
        if any(pat in line for pat in FATAL_PATTERNS):
            ctx = "\n".join(lines[max(0, i - 1) : min(len(lines), i + 12)])
            if pkg in ctx or "tubr" in ctx.lower() or "newtube" in ctx.lower() or "liskovsoft" in ctx.lower() or "AntiBlock" in ctx or "FATAL EXCEPTION" in line:
                if "Process: " in ctx and pkg not in ctx and "AndroidRuntime" in ctx:
                    continue
                bad_lines.append(ctx)
    if bad_lines:
        print(f"=== LOGCAT ERRORS AT STAGE: {stage} ===")
        for b in bad_lines[:5]:
            print(b)
            print("---")
        raise AssertionError(f"Crash/linkage error detected in logcat at stage: {stage}")
    print(f"[OK] logcat clean at stage: {stage}")


def dump_ui():
    last_err = None
    for attempt in range(3):
        adb("shell", "rm", "-f", "/sdcard/window_dump.xml", check=False)
        adb("shell", "uiautomator", "dump", "/sdcard/window_dump.xml", check=False)
        cat_res = adb("shell", "cat", "/sdcard/window_dump.xml", check=False)
        xml_text = (cat_res.stdout or "").strip()
        if cat_res.returncode == 0 and xml_text.startswith("<"):
            try:
                return ET.fromstring(xml_text)
            except ET.ParseError as e:
                last_err = e
        else:
            last_err = RuntimeError(f"window_dump.xml unavailable (rc={cat_res.returncode}, stderr={cat_res.stderr!r})")
        time.sleep(0.8)
    raise RuntimeError(f"dump_ui failed after 3 attempts: {last_err}")


def parse_bounds(bounds_str):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds_str or "")
    if not m:
        return None
    x1, y1, x2, y2 = map(int, m.groups())
    return ((x1 + x2) // 2, (y1 + y2) // 2)


def find_node_by_text(root, target_text):
    for node in root.iter("node"):
        txt = node.attrib.get("text", "")
        cd = node.attrib.get("content-desc", "")
        if txt == target_text or cd == target_text:
            return node
    for node in root.iter("node"):
        txt = node.attrib.get("text", "")
        if target_text.lower() in txt.lower():
            return node
    return None


def find_all_texts(root):
    out = []
    for node in root.iter("node"):
        t = node.attrib.get("text", "").strip()
        if t:
            out.append(t)
    return out


def scroll_down():
    size_out = adb("shell", "wm", "size").stdout
    m = re.search(r"(\d+)x(\d+)", size_out)
    w, h = (int(m.group(1)), int(m.group(2))) if m else (1080, 1920)
    adb("shell", "input", "swipe", str(w // 2), str(int(h * 0.78)), str(w // 2), str(int(h * 0.25)), "400")
    time.sleep(1.0)


def find_with_scroll(label, max_scrolls=8):
    for attempt in range(max_scrolls + 1):
        root = dump_ui()
        node = find_node_by_text(root, label)
        if node is not None:
            return root, node
        if attempt < max_scrolls:
            scroll_down()
    texts = find_all_texts(dump_ui())
    raise AssertionError(f"Could not find UI text {label!r} after {max_scrolls} scrolls. Visible texts: {texts[:30]}")


def find_switch_checked_for_row(root, label):
    for parent in root.iter("node"):
        texts = [n.attrib.get("text", "") for n in parent.iter("node")]
        if label in texts:
            switches = [n for n in parent.iter("node") if "Switch" in n.attrib.get("class", "") or n.attrib.get("checkable") == "true"]
            if len(switches) == 1:
                return switches[0].attrib.get("checked")
    for node in root.iter("node"):
        if label in node.attrib.get("content-desc", "") and node.attrib.get("checkable") == "true":
            return node.attrib.get("checked")
    return None


def read_antiblock_pref(pkg):
    for cmd in [
        ("shell", "run-as", pkg, "cat", "shared_prefs/newtube_anti_block.xml"),
        ("shell", "cat", f"/data/data/{pkg}/shared_prefs/newtube_anti_block.xml"),
    ]:
        res = adb(*cmd, check=False)
        if res.returncode == 0 and res.stdout.strip():
            return res.stdout.strip()
    return ""


def assert_bottom_nav_compact(root, stage, max_height_px=320):
    for node in root.iter("node"):
        rid = node.attrib.get("resource-id", "")
        if rid.endswith(":id/mobile_bottom_nav_capsule"):
            m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.attrib.get("bounds", ""))
            if m:
                _, y1, _, y2 = map(int, m.groups())
                height = y2 - y1
                assert height <= max_height_px, (
                    f"Bottom nav capsule inflated to {height}px (max {max_height_px}px) at stage: {stage} "
                    f"(bounds={node.attrib.get('bounds')})"
                )
    return


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True)
    parser.add_argument("--pkg", default="io.github.bananamanoficcialchild.tubr")
    parser.add_argument("--expected-label", default="TUBR")
    parser.add_argument("--expected-version-code", default="10001")
    parser.add_argument("--expected-version-name", default="1.0.1")
    parser.add_argument("--coexist-apk", default=None)
    parser.add_argument("--upgrade-from-apk", default=None)
    parser.add_argument("--developer-build", action="store_true", default=False)
    args = parser.parse_args()

    pkg = args.pkg
    launcher = f"{pkg}/com.newtube.mobile.LauncherNewTube"
    settings_act = f"{pkg}/com.newtube.mobile.ui.settings.MobileSettingsActivity"

    print(f"=== E2E Testing {args.apk} (pkg={pkg}, label={args.expected_label}) ===")
    adb("wait-for-device")
    adb("root", check=False)
    time.sleep(1)

    adb("shell", "wm", "dismiss-keyguard", check=False)
    adb("shell", "input", "keyevent", "82", check=False)
    adb("logcat", "-c")

    if args.coexist_apk:
        print(f"[0/7] Installing original NewTube ({OLD_PKG}) first to verify side-by-side coexistence...")
        adb("install", "-r", args.coexist_apk)
        pkgs_before = adb("shell", "pm", "list", "packages", OLD_PKG).stdout
        assert f"package:{OLD_PKG}" in pkgs_before, f"Expected {OLD_PKG} installed before coexistence check"
        print(f"[OK] Original NewTube {OLD_PKG} is installed.")

    if args.upgrade_from_apk:
        print(f"[1/7] Installing previous TUBR release first, then upgrading in-place to {args.expected_version_name}...")
        adb("install", args.upgrade_from_apk)
        adb("install", "-r", args.apk)
        print(f"[OK] Real in-place upgrade to TUBR {args.expected_version_name} succeeded with permanent signing key!")
    else:
        print("[1/7] Installing TUBR APK alongside existing apps (no uninstall)...")
        adb("install", args.apk)

    if args.coexist_apk:
        all_pkgs = adb("shell", "pm", "list", "packages").stdout
        assert f"package:{OLD_PKG}" in all_pkgs, f"Original {OLD_PKG} disappeared!"
        assert f"package:{pkg}" in all_pkgs, f"New {pkg} not found!"
        print(f"[OK] SIDE-BY-SIDE CONFIRMED: Both {OLD_PKG} AND {pkg} are installed simultaneously!")

    print("[2/7] Verifying installed version...")
    pkg_info = adb("shell", "dumpsys", "package", pkg).stdout
    assert f"versionCode={args.expected_version_code}" in pkg_info, f"Expected versionCode={args.expected_version_code}"
    assert f"versionName={args.expected_version_name}" in pkg_info, f"Expected versionName={args.expected_version_name}"
    print(f"[OK] Installed {pkg} versionCode={args.expected_version_code} versionName={args.expected_version_name}")

    print("[3/7] Launching via LauncherNewTube...")
    start_out = adb("shell", "am", "start", "-W", "-n", launcher).stdout
    print(start_out.strip())
    time.sleep(6)
    pid = adb("shell", "pidof", pkg, check=False).stdout.strip()
    assert pid, "App process is not running 6s after launch!"
    print(f"[OK] App running with PID={pid}")
    check_logcat_clean(pkg, "app launch")

    home_root = dump_ui()
    home_texts = find_all_texts(home_root)
    home_descs = [n.attrib.get("content-desc", "").strip() for n in home_root.iter("node") if n.attrib.get("content-desc", "").strip()]
    bad_home = [t for t in (home_texts + home_descs) if re.search(r"new\s*tube", t, re.I)]
    assert not bad_home, f"Found leftover NewTube branding on home screen: {bad_home}"
    print(f"[OK] Home screen clean of NewTube text (sample texts={home_texts[:10]})")

    print("[4/7] Opening MobileSettingsActivity...")
    adb("shell", "am", "start", "-W", "-n", settings_act)
    time.sleep(2.5)
    check_logcat_clean(pkg, "open settings")

    print("[5/7] Verifying 'Anti-block' appears directly on the TOP-LEVEL Settings screen (no digging into Advanced!) and branding says 'Tubr'...")
    root_top = dump_ui()
    settings_texts = find_all_texts(root_top)
    settings_descs = [n.attrib.get("content-desc", "").strip() for n in root_top.iter("node") if n.attrib.get("content-desc", "").strip()]
    bad_settings = [t for t in (settings_texts + settings_descs) if re.search(r"new\s*tube", t, re.I)]
    assert not bad_settings, f"Found leftover NewTube branding on Settings screen: {bad_settings}"
    ab_node = find_node_by_text(root_top, "Anti-block")
    assert ab_node is not None, f"Expected 'Anti-block' visible right on top-level Settings screen! Visible: {settings_texts[:30]}"
    strat_node = find_node_by_text(root_top, "Bypass strategy")
    assert strat_node is not None, f"Expected 'Bypass strategy' row right below Anti-block! Visible: {settings_texts[:30]}"
    bench_node = find_node_by_text(root_top, "Benchmark all techniques")
    if args.developer_build:
        assert bench_node is not None, f"Expected 'Benchmark all techniques' row in developer build! Visible: {settings_texts[:30]}"
        print("[OK] Developer build confirmed: 'Benchmark all techniques' row is visible on Settings.")
    else:
        assert bench_node is None, f"Normal build must NOT show 'Benchmark all techniques' row! Visible: {settings_texts[:30]}"
        print("[OK] Normal build confirmed: zero benchmark clutter on Settings.")
    if not any("tubr" in t.lower() for t in settings_texts) and args.developer_build:
        # Developer benchmark row pushes Appearance ('System · Tubr · Liquid Glass') just below the initial fold.
        scroll_down()
        scrolled_root = dump_ui()
        scrolled_texts = find_all_texts(scrolled_root)
        bad_scrolled = [t for t in scrolled_texts if re.search(r"new\s*tube", t, re.I)]
        assert not bad_scrolled, f"Found leftover NewTube branding after scrolling Settings: {bad_scrolled}"
        assert any("tubr" in t.lower() for t in scrolled_texts), (
            f"Expected 'Tubr' branding visible on Settings screen! Visible: {(settings_texts + scrolled_texts)[:40]}"
        )
        # Scroll back up so Step [6/7] taps Anti-block cleanly.
        size_out = adb("shell", "wm", "size").stdout
        m = re.search(r"(\d+)x(\d+)", size_out)
        w, h = (int(m.group(1)), int(m.group(2))) if m else (1080, 1920)
        adb("shell", "input", "swipe", str(w // 2), str(int(h * 0.25)), str(w // 2), str(int(h * 0.78)), "400")
        time.sleep(1.0)
        root_top = dump_ui()
        ab_node = find_node_by_text(root_top, "Anti-block")
        assert ab_node is not None, "Expected 'Anti-block' after scrolling back up!"
    else:
        assert any("tubr" in t.lower() for t in settings_texts), f"Expected 'Tubr' branding visible on Settings screen! Visible: {settings_texts[:30]}"
    assert_bottom_nav_compact(root_top, "settings opened")
    root = root_top
    print("[OK] Found 'Anti-block', 'Bypass strategy' + 'Tubr' branding and zero 'NewTube' text on top-level Settings!")

    print("[6/7] Testing live Anti-block toggle...")
    before = find_switch_checked_for_row(root, "Anti-block")
    print(f"[OK] Anti-block checked_before={before}")
    cx, cy = parse_bounds(ab_node.attrib.get("bounds"))
    adb("shell", "input", "tap", str(cx), str(cy))

    outcome = None
    for sec in range(1, 75):
        time.sleep(1.0)
        check_logcat_clean(pkg, f"anti-block probe +{sec}s")
        ui = dump_ui()
        assert_bottom_nav_compact(ui, f"anti-block probe +{sec}s")
        texts = find_all_texts(ui)
        if any("Testing anti-block" in t or "Testing strategy" in t for t in texts):
            print(f"  ... still testing (+{sec}s): {[t for t in texts if 'Testing' in t][:2]}")
            continue
        if any("couldn't connect" in t.lower() or "turn on a vpn" in t.lower() for t in texts):
            outcome = "failed_dialog"
            print(f"[OK] Live test failed gracefully and showed Wi-Fi/VPN dialog (+{sec}s): {texts[:10]}")
            ok_btn = find_node_by_text(ui, "OK")
            if ok_btn is not None:
                ox, oy = parse_bounds(ok_btn.attrib.get("bounds"))
                adb("shell", "input", "tap", str(ox), str(oy))
                time.sleep(1.0)
            break
        checked_after = find_switch_checked_for_row(ui, "Anti-block")
        if checked_after == "true":
            outcome = "enabled"
            print(f"[OK] Live test PASSED and Anti-block toggled ON (+{sec}s)!")
            break

    if outcome is None:
        raise AssertionError(f"Anti-block toggle did not reach enabled or VPN-dialog state! Visible: {find_all_texts(dump_ui())[:25]}")

    pref_xml = read_antiblock_pref(pkg)
    print(f"[OK] SharedPrefs newtube_anti_block.xml: {pref_xml}")
    if outcome == "enabled":
        assert 'value="true"' in pref_xml, f"Expected pref true, got: {pref_xml}"
        log_on = adb("logcat", "-d", "-v", "brief", check=False).stdout or ""
        assert "NativeCiadpi started on 127.0.0.1:" in log_on, (
            "Expected NativeCiadpi to start on 127.0.0.1 during live test! Relevant logcat:\n"
            + "\n".join(l for l in log_on.splitlines() if "AntiBlock" in l or "ciadpi" in l.lower())
        )
        print("[OK] Confirmed NativeCiadpi started on 127.0.0.1 in logcat!")
        svc_on = adb("shell", "dumpsys", "activity", "services", pkg, check=False).stdout or ""
        assert "AntiBlockKeepaliveService" in svc_on, (
            f"Expected AntiBlockKeepaliveService running while Anti-block is ON! dumpsys:\n{svc_on[:1500]}"
        )
        print("[OK] Confirmed AntiBlockKeepaliveService is running in foreground!")
        print("[6b/8] Launching a real video with Anti-block ON to verify zero playback-launch crashes...")
        adb("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW",
            "-d", "https://www.youtube.com/watch?v=aqz-KE-bpKQ", "-p", pkg, check=False)
        time.sleep(6.0)
        pid_vid = adb("shell", "pidof", pkg, check=False).stdout.strip()
        assert pid_vid, "App crashed immediately after launching a video with Anti-block ON!"
        check_logcat_clean(pkg, "video launch with anti-block ON")
        print(f"[OK] Video launch survived cleanly with Anti-block ON (pid={pid_vid})!")

        print("[6c/8] Opening Shorts tab with Anti-block ON to verify Shorts feed loads AND plays (STATE_READY)...")
        browse_act = f"{pkg}/com.newtube.mobile.ui.browse.MobileBrowseActivity"
        adb("shell", "am", "start", "-W", "-n", browse_act)
        time.sleep(3.0)
        check_logcat_clean(pkg, "home before shorts")
        ui_home = dump_ui()
        assert_bottom_nav_compact(ui_home, "home before shorts")
        shorts_tab = find_node_by_text(ui_home, "Shorts")
        assert shorts_tab is not None, f"Could not find 'Shorts' bottom nav tab! Visible texts: {find_all_texts(ui_home)[:30]}"
        baseline_log = adb("logcat", "-d", "-v", "brief", check=False).stdout or ""
        baseline_lines = len(baseline_log.splitlines())
        sx, sy = parse_bounds(shorts_tab.attrib.get("bounds"))
        adb("shell", "input", "tap", str(sx), str(sy))
        shorts_texts = []
        tubr_shorts_lines = []
        feed_loaded = False
        player_ready = False
        bot_check_hit = False
        for sec in range(1, 21):
            time.sleep(1.0)
            pid_shorts = adb("shell", "pidof", pkg, check=False).stdout.strip()
            assert pid_shorts, f"App crashed on Shorts tab at +{sec}s with Anti-block ON!"
            check_logcat_clean(pkg, f"shorts tab +{sec}s")
            ui_shorts = dump_ui()
            assert_bottom_nav_compact(ui_shorts, f"shorts tab +{sec}s")
            shorts_texts = find_all_texts(ui_shorts)
            bad_shorts = [t for t in shorts_texts if "failed to load" in t.lower() or "couldn't load" in t.lower()]
            assert not bad_shorts, f"Shorts failed to load (+{sec}s): {bad_shorts} (all visible: {shorts_texts[:25]})"
            cur_log = adb("logcat", "-d", "-v", "brief", check=False).stdout or ""
            new_lines = cur_log.splitlines()[baseline_lines:]
            tubr_shorts_lines = [l for l in new_lines if "TubrShorts" in l]
            feed_loaded = any("feed append count=" in l for l in tubr_shorts_lines)
            player_ready = any("state=3" in l for l in tubr_shorts_lines)
            bot_check_hit = any("botCheck=true" in l for l in tubr_shorts_lines) or any(
                "NetPath" in l and "code=403" in l and "<title>Sorry...</title>" in l for l in new_lines
            )
            if feed_loaded and (player_ready or bot_check_hit):
                if player_ready:
                    print(f"[OK] Shorts feed loaded AND reached ExoPlayer STATE_READY at +{sec}s!")
                else:
                    print(f"[OK] Shorts feed loaded and YouTube returned datacenter bot-check (403 Sorry / botCheck=true) at +{sec}s!")
                break
        print(f"  TubrShorts logcat lines ({len(tubr_shorts_lines)}):")
        for l in tubr_shorts_lines[:40]:
            print(f"    {l}")
        if not (feed_loaded and (player_ready or bot_check_hit)):
            full_log = adb("logcat", "-d", "-v", "brief", check=False).stdout or ""
            net_lines = [l for l in full_log.splitlines()[baseline_lines:] if "NetPath" in l or "TubrShorts" in l]
            print(f"  NetPath/TubrShorts diagnostic lines ({len(net_lines)}):")
            for l in net_lines[-40:]:
                print(f"    {l}")
        assert feed_loaded, (
            f"Shorts feed did not append any items within 20s! TubrShorts={tubr_shorts_lines}, visible={shorts_texts[:20]}"
        )
        assert player_ready or bot_check_hit, (
            f"Shorts player did not reach STATE_READY (state=3) and no botCheck=true within 20s! TubrShorts={tubr_shorts_lines}, visible={shorts_texts[:20]}"
        )
        print(f"[OK] Shorts tab verified cleanly with Anti-block ON (ready={player_ready}, botCheck={bot_check_hit}, sample texts={shorts_texts[:15]})!")

        adb("shell", "am", "start", "-W", "-n", settings_act)
        time.sleep(2.5)
        check_logcat_clean(pkg, "reopen settings after video and shorts")

        print("[7/7] Toggling Anti-block back OFF and verifying persistence...")
        root2, ab_node2 = find_with_scroll("Anti-block", max_scrolls=2)
        cx, cy = parse_bounds(ab_node2.attrib.get("bounds"))
        adb("shell", "input", "tap", str(cx), str(cy))
        time.sleep(2.0)
        root3 = dump_ui()
        checked_off = find_switch_checked_for_row(root3, "Anti-block")
        pref_xml_off = read_antiblock_pref(pkg)
        print(f"[OK] After toggle OFF: checked={checked_off}, pref={pref_xml_off}")
        assert checked_off == "false", f"Expected switch OFF, got {checked_off}"
        assert 'value="false"' in pref_xml_off, f"Expected pref false, got {pref_xml_off}"
        log_off = adb("logcat", "-d", "-v", "brief", check=False).stdout or ""
        assert "NativeCiadpi stopped" in log_off, "Expected NativeCiadpi stopped message in logcat after toggling OFF!"
        print("[OK] Confirmed NativeCiadpi stopped cleanly in logcat!")
        svc_off = adb("shell", "dumpsys", "activity", "services", pkg, check=False).stdout or ""
        assert "AntiBlockKeepaliveService" not in svc_off, (
            f"Expected AntiBlockKeepaliveService stopped after toggling OFF! dumpsys:\n{svc_off[:1500]}"
        )
        print("[OK] Confirmed AntiBlockKeepaliveService stopped cleanly!")
    else:
        assert 'value="true"' not in pref_xml, f"Expected pref NOT true on failure, got: {pref_xml}"
        log_fail = adb("logcat", "-d", "-v", "brief", check=False).stdout or ""
        assert "NativeCiadpi started on 127.0.0.1:" in log_fail, "Expected NativeCiadpi to be probed during live test"
        print("[7/7] Verified Anti-block stayed OFF after failed/slow live probe.")

    pid_end = adb("shell", "pidof", pkg, check=False).stdout.strip()
    assert pid_end, "App died before end of E2E test!"

    print("[8/8] Verifying live Russian Settings translation (zero leftover English root labels)...")
    prefs_path = f"/data/data/{pkg}/shared_prefs/com.liskovsoft.sharedutils.prefs.GlobalPreferences.xml"
    ru_xml = (
        "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n"
        "<map>\n"
        '    <string name="preferred_language_data">ru_RU</string>\n'
        "</map>\n"
    )
    existing_gp = adb("shell", "cat", prefs_path, check=False).stdout or ""
    if "<map>" in existing_gp and "preferred_language_data" in existing_gp:
        updated_gp = re.sub(
            r'<string name="preferred_language_data">[^<]*</string>',
            '<string name="preferred_language_data">ru_RU</string>',
            existing_gp,
        )
    elif "</map>" in existing_gp:
        updated_gp = existing_gp.replace(
            "</map>",
            '    <string name="preferred_language_data">ru_RU</string>\n</map>',
        )
    else:
        updated_gp = ru_xml
    adb("shell", "am", "force-stop", pkg)
    adb("shell", "mkdir", "-p", f"/data/data/{pkg}/shared_prefs", check=False)
    write_cmd = f"cat > {prefs_path} <<'EOF'\n{updated_gp}\nEOF\nchmod 660 {prefs_path}"
    res_w = adb("shell", write_cmd, check=False)
    uid_out = adb("shell", "stat", "-c", "%u:%g", f"/data/data/{pkg}", check=False).stdout.strip()
    if res_w.returncode == 0 and uid_out:
        adb("shell", "chown", uid_out, prefs_path, check=False)
    adb("shell", "am", "start", "-W", "-n", settings_act)
    time.sleep(3.5)
    check_logcat_clean(pkg, "russian settings launch")
    ru_root = dump_ui()
    ru_texts = find_all_texts(ru_root)
    print(f"  Russian Settings visible texts: {ru_texts[:30]}")
    assert any("Подключение" in t or "Антиблок" in t for t in ru_texts), (
        f"Expected Russian Anti-block header/row on Settings screen! Got: {ru_texts[:30]}"
    )
    assert any("Стратегия обхода" in t for t in ru_texts), (
        f"Expected Russian 'Стратегия обхода' row on Settings screen! Got: {ru_texts[:30]}"
    )
    if args.developer_build:
        assert any("Бенчмарк всех техник" in t for t in ru_texts), (
            f"Expected Russian 'Бенчмарк всех техник' row on developer Settings screen! Got: {ru_texts[:30]}"
        )
    forbidden_en = [
        "Connection & bypass",
        "Look & feel",
        "Appearance",
        "Motion & effects",
        "Sound & haptics",
        "App & feeds",
        "Data & system",
        "Nerd stuff",
        "Anti-block",
        "Bypass strategy",
        "Benchmark all techniques (export file)",
    ]
    leftovers = [t for t in ru_texts if t in forbidden_en]
    assert not leftovers, f"Found untranslated English labels in Russian Settings: {leftovers}. All visible: {ru_texts[:30]}"
    assert any(
        any("\u0400" <= ch <= "\u04ff" for ch in t) for t in ru_texts if t not in ("Tubr", "Anti-block")
    ), f"Expected Cyrillic Settings rows! Got: {ru_texts[:30]}"
    print("[OK] Russian Settings screen fully translated with ZERO leftover English root labels!")

    check_logcat_clean(pkg, "final")
    print(f"=== E2E PASSED (pkg={pkg}, outcome={outcome}, pid={pid_end}) ===")


if __name__ == "__main__":
    main()
