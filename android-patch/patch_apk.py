#!/usr/bin/env python3
import argparse
import glob
import os
import re
import shutil
import subprocess
import tempfile


def find_single(root, pattern):
    matches = glob.glob(os.path.join(root, "smali*", pattern))
    if len(matches) != 1:
        raise RuntimeError(f"Expected 1 match for {pattern}, found {len(matches)}: {matches}")
    return matches[0]


def replace_method_region(path, method_header_sub, transform):
    with open(path, "r", encoding="utf-8") as f:
        text = f.read()

    pattern = re.compile(
        rf"(^\.method [^\n]*{re.escape(method_header_sub)}[^\n]*\n)(.*?)(^\.end method\b)",
        re.MULTILINE | re.DOTALL,
    )
    matches = list(pattern.finditer(text))
    if len(matches) != 1:
        raise RuntimeError(f"Expected 1 method matching {method_header_sub!r} in {path}, found {len(matches)}")

    m = matches[0]
    new_body = transform(m.group(2))
    updated = text[: m.start(2)] + new_body + text[m.end(2) :]
    with open(path, "w", encoding="utf-8") as f:
        f.write(updated)
    print(f"  [hooked] {os.path.basename(path)} :: {method_header_sub}")


def next_smali_dir(unpacked_dir):
    max_idx = 1
    for name in os.listdir(unpacked_dir):
        if name == "smali":
            max_idx = max(max_idx, 1)
        elif name.startswith("smali_classes"):
            suffix = name[len("smali_classes") :]
            if suffix.isdigit():
                max_idx = max(max_idx, int(suffix))
    return os.path.join(unpacked_dir, f"smali_classes{max_idx + 1}")


def run(cmd):
    print("+", " ".join(cmd))
    subprocess.run(cmd, check=True)


def hook_mobile_main_application(unpacked):
    path = find_single(unpacked, "com/newtube/mobile/MobileMainApplication.smali")

    def tx(body):
        target = "    move-object/from16 v0, p0\n"
        if body.count(target) != 1:
            raise RuntimeError("Could not find unique move-object/from16 v0, p0 in MobileMainApplication.onCreate")
        inject = (
            target
            + "\n    invoke-static {v0}, Lcom/newtube/mobile/ui/common/AntiBlockPrefs;->init(Landroid/content/Context;)V\n"
        )
        return body.replace(target, inject, 1)

    replace_method_region(path, " onCreate()V", tx)


def hook_okhttp_commons(unpacked):
    path = find_single(unpacked, "com/liskovsoft/sharedutils/okhttp/OkHttpCommons.smali")

    def tx(body):
        proxy_call = "    invoke-static {p0}, Lcom/liskovsoft/sharedutils/okhttp/OkHttpCommons;->setupProxy(Lokhttp3/OkHttpClient$Builder;)V\n"
        if body.count(proxy_call) != 1:
            raise RuntimeError("Could not find unique setupProxy call in OkHttpCommons.setupBuilder")
        # Keep .locals and .param lines, replace the DNS switch block before setupProxy, and strip :pswitch_data_0.
        head_match = re.match(r"(\s*\.locals \d+\s*\n(?:\s*\.param[^\n]*\n)*)", body)
        if not head_match:
            raise RuntimeError("Could not find locals/param preamble in OkHttpCommons.setupBuilder")
        prefix = head_match.group(1)
        idx = body.index(proxy_call)
        tail = body[idx:]
        tail = re.sub(r"\n\s*:pswitch_data_0\s*\n\s*\.packed-switch[\s\S]*?\.end packed-switch\s*\n?", "\n", tail)
        hook_line = (
            "\n    invoke-static {p0}, Lcom/liskovsoft/sharedutils/okhttp/AntiBlockHook;->configureApiBuilder(Lokhttp3/OkHttpClient$Builder;)V\n\n"
        )
        return prefix + hook_line + tail

    replace_method_region(path, "setupBuilder(Lokhttp3/OkHttpClient$Builder;)Lokhttp3/OkHttpClient$Builder;", tx)


def hook_media_http_client(unpacked):
    path = find_single(unpacked, "com/newtube/mobile/player/MediaHttpClient.smali")

    def tx(body):
        anchor = "    invoke-static {}, Lcom/newtube/mobile/player/MediaAddressPreference;->shared()Lcom/newtube/mobile/player/MediaAddressPreference;\n"
        dns_line = "    sget-object v2, Lokhttp3/Dns;->SYSTEM:Lokhttp3/Dns;\n"
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique MediaAddressPreference.shared() anchor in MediaHttpClient.build")
        if body.count(dns_line) != 1:
            raise RuntimeError("Could not find unique Dns.SYSTEM line in MediaHttpClient.build")
        body = body.replace(
            anchor,
            "    invoke-static {v0}, Lcom/liskovsoft/sharedutils/okhttp/AntiBlockHook;->configureMediaBuilder(Lokhttp3/OkHttpClient$Builder;)V\n\n"
            + anchor,
            1,
        )
        body = body.replace(
            dns_line,
            "    invoke-static {}, Lcom/liskovsoft/sharedutils/okhttp/AntiBlockHook;->getMediaUpstreamDns()Lokhttp3/Dns;\n\n    move-result-object v2\n",
            1,
        )
        return body

    replace_method_region(path, "build(Lokhttp3/OkHttpClient;)Lokhttp3/OkHttpClient;", tx)


def hook_settings_page_fragment(unpacked):
    path = find_single(unpacked, "com/newtube/mobile/ui/settings/SettingsPageFragment.smali")

    def tx(body):
        head_match = re.match(r"(\s*\.locals \d+\s*\n(?:\s*\.param[^\n]*\n)*)", body)
        if not head_match:
            raise RuntimeError("Could not find locals/param preamble in SettingsPageFragment.onRowClicked")
        prefix = head_match.group(1)
        inject = (
            "\n    invoke-static {p0}, Lcom/newtube/mobile/ui/settings/AntiBlockSettingsHelper;->setActivePage(Lcom/newtube/mobile/ui/settings/SettingsPageFragment;)V\n"
        )
        return prefix + inject + body[head_match.end() :]

    replace_method_region(path, "onRowClicked(Lcom/newtube/mobile/ui/settings/SettingsRow;)V", tx)


def hook_player_pages(unpacked):
    path = find_single(unpacked, "com/newtube/mobile/ui/settings/PlayerPages.smali")

    def tx_append(body):
        anchor = '    .local v2, "networkData":Lcom/liskovsoft/smartyoutubetv2/common/prefs/NetworkData;\n'
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique networkData local in PlayerPages.appendAdvancedNetworkRows")
        return body.replace(
            anchor,
            anchor
            + "\n    invoke-static {p0, p1}, Lcom/newtube/mobile/ui/settings/AntiBlockSettingsHelper;->appendRow(Landroid/content/Context;Ljava/util/List;)V\n",
            1,
        )

    def tx_proxy(body):
        block = re.compile(
            r"    if-eqz p3, :cond_0\s*\n\s*const/4 v0, 0x1\s*\n\s*goto :goto_0\s*\n\s*:cond_0\s*\n\s*const/4 v0, 0x2\s*\n\s*:goto_0\s*\n"
        )
        if len(block.findall(body)) != 1:
            raise RuntimeError("Could not find unique proxy dataSource branch in lambda$appendAdvancedNetworkRows$0")
        return block.sub(
            "    invoke-static {p2, p3}, Lcom/newtube/mobile/ui/settings/AntiBlockSettingsHelper;->proxyDataSource(Landroid/content/Context;Z)I\n\n    move-result v0\n\n",
            body,
            count=1,
        )

    replace_method_region(path, "appendAdvancedNetworkRows(", tx_append)
    replace_method_region(path, "lambda$appendAdvancedNetworkRows$0(", tx_proxy)


def hook_settings_pages_root(unpacked):
    path = find_single(unpacked, "com/newtube/mobile/ui/settings/SettingsPages.smali")

    def tx(body):
        anchor = '    const-string v3, "Look & feel"\n'
        if body.count(anchor) != 1:
            raise RuntimeError('Could not find unique "Look & feel" anchor in SettingsPages.root')
        inject = (
            "    invoke-static {p0, v0}, Lcom/newtube/mobile/ui/settings/AntiBlockSettingsHelper;->appendTopLevelSection(Landroid/content/Context;Ljava/util/List;)V\n\n"
        )
        return body.replace(anchor, inject + anchor, 1)

    replace_method_region(path, "private static root(Landroid/content/Context;)", tx)


def hook_app_version_checker(unpacked):
    path = find_single(unpacked, "com/liskovsoft/appupdatechecker2/core/AppVersionChecker.smali")

    def tx(body):
        head_match = re.match(r"(\s*\.locals \d+\s*\n(?:\s*\.param[^\n]*\n)*)", body)
        if not head_match:
            raise RuntimeError("Could not find locals/param preamble in AppVersionChecker.triggerFromJson")
        prefix = head_match.group(1)
        inject = (
            "\n    iget-object v0, p0, Lcom/liskovsoft/appupdatechecker2/core/AppVersionChecker;->mContext:Landroid/content/Context;\n\n"
            "    iget v1, p0, Lcom/liskovsoft/appupdatechecker2/core/AppVersionChecker;->mCurrentAppVersion:I\n\n"
            "    invoke-static {v0, p1, v1}, Lcom/newtube/mobile/ui/common/AntiBlockUpdateGate;->transformManifest(Landroid/content/Context;Lorg/json/JSONObject;I)Lorg/json/JSONObject;\n\n"
            "    move-result-object p1\n"
        )
        return prefix + inject + body[head_match.end() :]

    replace_method_region(path, "triggerFromJson(Lorg/json/JSONObject;)V", tx)


def inject_native_libs(unpacked, native_libs_dir):
    lib_root = os.path.join(unpacked, "lib")
    if not os.path.isdir(lib_root):
        raise RuntimeError(f"No lib/ directory found in unpacked APK: {lib_root}")
    abis = sorted(d for d in os.listdir(lib_root) if os.path.isdir(os.path.join(lib_root, d)))
    if not abis:
        raise RuntimeError(f"No ABI subdirectories found under {lib_root}")
    for abi in abis:
        src = os.path.join(native_libs_dir, abi, "libciadpi.so")
        if not os.path.isfile(src):
            raise RuntimeError(f"Missing native library for ABI {abi}: {src}")
        dst = os.path.join(lib_root, abi, "libciadpi.so")
        shutil.copy2(src, dst)
        print(f"  [native] Injected lib/{abi}/libciadpi.so ({os.path.getsize(dst)} bytes)")


def rebrand_for_tubr(unpacked, new_pkg, app_name, update_repo, update_json, branding_dir):
    old_pkg = "io.github.aleixrodriala.arc.debug"

    # 1. AndroidManifest.xml: rename package + all permissions + all provider authorities so TUBR installs side-by-side.
    manifest_path = os.path.join(unpacked, "AndroidManifest.xml")
    with open(manifest_path, "r", encoding="utf-8") as f:
        manifest = f.read()

    old_pkg_attr = f'package="{old_pkg}"'
    assert old_pkg_attr in manifest, f"Expected {old_pkg_attr} in AndroidManifest.xml"
    manifest = manifest.replace(old_pkg_attr, f'package="{new_pkg}"', 1)
    replaced_prefix_count = manifest.count(f"{old_pkg}.")
    manifest = manifest.replace(f"{old_pkg}.", f"{new_pkg}.")
    assert old_pkg not in manifest, f"Leftover {old_pkg} reference found in AndroidManifest.xml!"
    with open(manifest_path, "w", encoding="utf-8") as f:
        f.write(manifest)
    print(f"  [rebrand] Manifest package={new_pkg} ({replaced_prefix_count} permission/authority prefixes renamed)")

    # 2. res/values/strings.xml: rename app_name only (keep every other inside UI string identical).
    strings_path = os.path.join(unpacked, "res", "values", "strings.xml")
    with open(strings_path, "r", encoding="utf-8") as f:
        strings = f.read()
    strings, n_name = re.subn(
        r'(<string name="app_name">)[^<]*(</string>)',
        rf"\g<1>{app_name}\g<2>",
        strings,
        count=1,
    )
    assert n_name == 1, f"Failed to update app_name in strings.xml (n={n_name})"
    with open(strings_path, "w", encoding="utf-8") as f:
        f.write(strings)
    print(f"  [rebrand] app_name={app_name}")

    # 3. res/values/arrays.xml: point self-updater strictly to the TUBR GitHub repo.
    arrays_path = os.path.join(unpacked, "res", "values", "arrays.xml")
    with open(arrays_path, "r", encoding="utf-8") as f:
        arrays = f.read()
    new_update_block = (
        '<string-array name="update_urls">\n'
        f'        <item>https://github.com/{update_repo}/releases/latest/download/{update_json}</item>\n'
        f'        <item>https://github.com/{update_repo}/releases/download/latest/{update_json}</item>\n'
        f'        <item>https://raw.githubusercontent.com/{update_repo}/main/{update_json}</item>\n'
        '    </string-array>'
    )
    arrays, n_upd = re.subn(
        r'<string-array name="update_urls">[\s\S]*?</string-array>',
        new_update_block,
        arrays,
        count=1,
    )
    assert n_upd == 1, f"Failed to update update_urls in arrays.xml (n={n_upd})"
    with open(arrays_path, "w", encoding="utf-8") as f:
        f.write(arrays)
    print(f"  [rebrand] update_urls -> {update_repo} ({update_json})")

    # 4. Minimalist Red "T" adaptive icon VectorDrawables (all 9 themes + monochrome + v31) + legacy PNG densities.
    if branding_dir:
        drawable_src = os.path.join(branding_dir, "drawable")
        drawable_dst = os.path.join(unpacked, "res", "drawable")
        replaced_xmls = 0
        for fn in sorted(os.listdir(drawable_src)):
            if fn.endswith(".xml"):
                shutil.copy2(os.path.join(drawable_src, fn), os.path.join(drawable_dst, fn))
                replaced_xmls += 1
        assert replaced_xmls >= 11, f"Expected >= 11 branding drawable XMLs, got {replaced_xmls}"

        v31_src = os.path.join(branding_dir, "drawable-v31")
        v31_dst = os.path.join(unpacked, "res", "drawable-v31")
        replaced_v31 = 0
        if os.path.isdir(v31_src):
            os.makedirs(v31_dst, exist_ok=True)
            for fn in sorted(os.listdir(v31_src)):
                if fn.endswith(".xml"):
                    shutil.copy2(os.path.join(v31_src, fn), os.path.join(v31_dst, fn))
                    replaced_v31 += 1
        assert replaced_v31 >= 1, f"Expected >= 1 branding drawable-v31 XML, got {replaced_v31}"

        replaced_pngs = 0
        for density in ("mipmap-mdpi", "mipmap-hdpi", "mipmap-xhdpi", "mipmap-xxhdpi", "mipmap-xxxhdpi"):
            src = os.path.join(branding_dir, density, "app_icon.png")
            assert os.path.isfile(src), f"Missing branding PNG: {src}"
            for candidate in (density, f"{density}-v4"):
                dst_dir = os.path.join(unpacked, "res", candidate)
                if os.path.isdir(dst_dir):
                    shutil.copy2(src, os.path.join(dst_dir, "app_icon.png"))
                    replaced_pngs += 1
        assert replaced_pngs >= 5, f"Expected to replace at least 5 mipmap app_icon.png files, got {replaced_pngs}"
        print(f"  [rebrand] Applied minimalist TUBR T logo ({replaced_xmls} drawable XMLs, {replaced_v31} v31 XML, {replaced_pngs} PNGs)")


def bump_version(unpacked, version_code, version_name):
    yml_path = os.path.join(unpacked, "apktool.yml")
    with open(yml_path, "r", encoding="utf-8") as f:
        yml = f.read()

    yml, n1 = re.subn(r"(?m)^(\s*versionCode:\s*)['\"]?\d+['\"]?$", rf"\g<1>{version_code}", yml)
    yml, n2 = re.subn(r"(?m)^(\s*versionName:\s*)['\"]?[^'\"\n]+['\"]?$", rf"\g<1>{version_name}", yml)
    if n1 != 1 or n2 != 1:
        raise RuntimeError(f"Failed to update versionInfo in apktool.yml (n1={n1}, n2={n2})")
    with open(yml_path, "w", encoding="utf-8") as f:
        f.write(yml)
    print(f"  [version] versionCode={version_code}, versionName={version_name}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--input", required=True)
    parser.add_argument("--output", required=True)
    parser.add_argument("--smali-dir", required=True)
    parser.add_argument("--apktool", required=True)
    parser.add_argument("--build-tools", required=True)
    parser.add_argument("--keystore", required=True)
    parser.add_argument("--ks-pass-env", default="TUBR_KEYSTORE_PASSWORD")
    parser.add_argument("--key-alias-env", default="TUBR_KEY_ALIAS")
    parser.add_argument("--key-pass-env", default="TUBR_KEY_PASSWORD")
    parser.add_argument("--native-libs", default=None)
    parser.add_argument("--package-name", default="io.github.bananamanoficcialchild.tubr")
    parser.add_argument("--app-name", default="TUBR")
    parser.add_argument("--update-repo", default="bananamanoficcialchild-sys/TUBR")
    parser.add_argument("--update-json-name", default="tubr.json")
    parser.add_argument("--branding-dir", default=None)
    parser.add_argument("--version-code", default="10000")
    parser.add_argument("--version-name", default="1.0.0")
    args = parser.parse_args()

    ks_pass = os.environ.get(args.ks_pass_env) or "android"
    key_alias = os.environ.get(args.key_alias_env) or "androiddebugkey"
    key_pass = os.environ.get(args.key_pass_env) or ks_pass

    work = tempfile.mkdtemp(prefix="tubr-patch-")
    try:
        unpacked = os.path.join(work, "apk")
        unsigned_apk = os.path.join(work, "unsigned.apk")
        aligned_apk = os.path.join(work, "aligned.apk")

        run(["java", "-jar", args.apktool, "d", "-f", "-o", unpacked, args.input])

        target_smali = next_smali_dir(unpacked)
        print(f"  [inject] Copying patch smali into {target_smali}")
        shutil.copytree(args.smali_dir, target_smali)

        if args.native_libs:
            inject_native_libs(unpacked, args.native_libs)

        rebrand_for_tubr(
            unpacked,
            args.package_name,
            args.app_name,
            args.update_repo,
            args.update_json_name,
            args.branding_dir,
        )

        hook_mobile_main_application(unpacked)
        hook_okhttp_commons(unpacked)
        hook_media_http_client(unpacked)
        hook_settings_page_fragment(unpacked)
        hook_player_pages(unpacked)
        hook_settings_pages_root(unpacked)
        hook_app_version_checker(unpacked)
        bump_version(unpacked, args.version_code, args.version_name)

        run(["java", "-jar", args.apktool, "b", "-f", "-o", unsigned_apk, unpacked])
        run([os.path.join(args.build_tools, "zipalign"), "-p", "-f", "4", unsigned_apk, aligned_apk])

        os.makedirs(os.path.dirname(os.path.abspath(args.output)), exist_ok=True)
        run(
            [
                os.path.join(args.build_tools, "apksigner"),
                "sign",
                "--v4-signing-enabled",
                "false",
                "--ks",
                args.keystore,
                "--ks-pass",
                f"pass:{ks_pass}",
                "--key-pass",
                f"pass:{key_pass}",
                "--ks-key-alias",
                key_alias,
                "--out",
                args.output,
                aligned_apk,
            ]
        )
        run([os.path.join(args.build_tools, "apksigner"), "verify", args.output])
        print(f"SUCCESS: {args.output}")
    finally:
        shutil.rmtree(work, ignore_errors=True)


if __name__ == "__main__":
    main()
