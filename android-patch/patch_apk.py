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

    def tx_advanced(body):
        anchor = "    new-instance v1, Lcom/newtube/mobile/ui/settings/SettingsPages$Page;\n"
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique SettingsPages$Page anchor in PlayerPages.advanced")
        inject = (
            "    invoke-static {p0, v0}, Lcom/newtube/mobile/ui/settings/AntiBlockSettingsHelper;->appendDeveloperUpdatesRow(Landroid/content/Context;Ljava/util/List;)V\n\n"
        )
        return body.replace(anchor, inject + anchor, 1)

    replace_method_region(path, "appendAdvancedNetworkRows(", tx_append)
    replace_method_region(path, "lambda$appendAdvancedNetworkRows$0(", tx_proxy)
    replace_method_region(
        path,
        "public static advanced(Landroid/content/Context;)Lcom/newtube/mobile/ui/settings/SettingsPages$Page;",
        tx_advanced,
    )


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


def hook_media3_source_factory(unpacked):
    path = find_single(unpacked, "com/newtube/mobile/player/Media3SourceFactory.smali")

    def tx(body):
        anchor = "    const-class v0, Lcom/newtube/mobile/player/Media3SourceFactory;\n\n    monitor-enter v0\n"
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique monitor-enter anchor in Media3SourceFactory.shouldBypassCronet")
        inject = (
            "    invoke-static {}, Lcom/liskovsoft/sharedutils/okhttp/AntiBlockHook;->shouldBypassCronet()Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_ab_stock\n\n"
            "    const/4 v0, 0x1\n\n"
            "    return v0\n\n"
            "    :cond_ab_stock\n"
            + anchor
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(path, "public static declared-synchronized shouldBypassCronet(Landroid/content/Context;)Z", tx)


def hook_okhttp_warmer(unpacked):
    warmer_path = find_single(unpacked, "com/newtube/mobile/player/MediaPathRouting$OkHttpWarmer.smali")

    def tx_warmer(body):
        anchor = (
            "    if-eqz v0, :cond_2\n\n"
            "    invoke-static {}, Lcom/newtube/mobile/player/MediaPathRouting;->-$$Nest$sfgetVERDICTS()Lcom/newtube/mobile/player/MediaPathVerdicts;\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique VERDICTS anchor in OkHttpWarmer.warmThroughCronet")
        inject = (
            "    if-eqz v0, :cond_2\n\n"
            "    invoke-static {}, Lcom/liskovsoft/sharedutils/okhttp/AntiBlockHook;->shouldBypassCronet()Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_ab_warmer_stock\n\n"
            '    const-string v0, "antiblock"\n\n'
            "    invoke-direct {p0, p1, v0}, Lcom/newtube/mobile/player/MediaPathRouting$OkHttpWarmer;->claim(Ljava/lang/String;Ljava/lang/String;)Lokhttp3/OkHttpClient;\n\n"
            "    move-result-object v1\n\n"
            "    if-eqz v1, :cond_ab_warmer_done\n\n"
            "    invoke-static {v1, p1}, Lcom/newtube/mobile/player/MediaPathRouting$OkHttpWarmer;->warm(Lokhttp3/OkHttpClient;Ljava/lang/String;)V\n\n"
            "    :cond_ab_warmer_done\n"
            "    const/4 v2, 0x0\n\n"
            "    return v2\n\n"
            "    :cond_ab_warmer_stock\n"
            "    invoke-static {}, Lcom/newtube/mobile/player/MediaPathRouting;->-$$Nest$sfgetVERDICTS()Lcom/newtube/mobile/player/MediaPathVerdicts;\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(warmer_path, "warmThroughCronet(Ljava/lang/String;)Z", tx_warmer)

    routing_path = find_single(unpacked, "com/newtube/mobile/player/MediaPathRouting.smali")

    def tx_routing(body):
        anchor = (
            "    if-eqz v0, :cond_0\n\n"
            "    sget-object v0, Lcom/newtube/mobile/player/MediaPathVerdicts$Kind;->CRONET_STALL:Lcom/newtube/mobile/player/MediaPathVerdicts$Kind;\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique CRONET_STALL anchor in MediaPathRouting.warmsOverOkHttp")
        inject = (
            "    if-eqz v0, :cond_0\n\n"
            "    invoke-static {}, Lcom/liskovsoft/sharedutils/okhttp/AntiBlockHook;->shouldBypassCronet()Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_ab_warm_stock\n\n"
            "    const/4 v0, 0x1\n\n"
            "    return v0\n\n"
            "    :cond_ab_warm_stock\n"
            "    sget-object v0, Lcom/newtube/mobile/player/MediaPathVerdicts$Kind;->CRONET_STALL:Lcom/newtube/mobile/player/MediaPathVerdicts$Kind;\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(routing_path, "warmsOverOkHttp(Lcom/newtube/mobile/player/MediaPathVerdicts;Ljava/lang/String;Ljava/lang/String;)Z", tx_routing)


def hook_shorts_speed(unpacked):
    shorts_path = find_single(unpacked, "com/newtube/mobile/ui/browse/ShortsFeedController.smali")

    def tx_ensure_player(body):
        anchor = (
            "    invoke-virtual {v0, v1}, Landroidx/media3/exoplayer/ExoPlayer$Builder;->setLoadControl(Landroidx/media3/exoplayer/LoadControl;)Landroidx/media3/exoplayer/ExoPlayer$Builder;\n\n"
            "    move-result-object v0\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique setLoadControl anchor in ShortsFeedController.ensurePlayer")
        inject = (
            anchor
            + "\n"
            + "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mSourceFactory:Lcom/newtube/mobile/player/Media3SourceFactory;\n\n"
            + "    if-eqz v1, :cond_ab_bw_skip\n\n"
            + "    invoke-virtual {v1}, Lcom/newtube/mobile/player/Media3SourceFactory;->getBandwidthMeter()Landroidx/media3/exoplayer/upstream/BandwidthMeter;\n\n"
            + "    move-result-object v1\n\n"
            + "    if-eqz v1, :cond_ab_bw_skip\n\n"
            + "    invoke-virtual {v0, v1}, Landroidx/media3/exoplayer/ExoPlayer$Builder;->setBandwidthMeter(Landroidx/media3/exoplayer/upstream/BandwidthMeter;)Landroidx/media3/exoplayer/ExoPlayer$Builder;\n\n"
            + "    move-result-object v0\n\n"
            + "    :cond_ab_bw_skip\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(shorts_path, "private ensurePlayer()V", tx_ensure_player)

    def tx_ensure_preload_player(body):
        anchor = (
            "    invoke-virtual {v0, v1}, Landroidx/media3/exoplayer/ExoPlayer$Builder;->setLoadControl(Landroidx/media3/exoplayer/LoadControl;)Landroidx/media3/exoplayer/ExoPlayer$Builder;\n\n"
            "    move-result-object v0\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique setLoadControl anchor in ShortsFeedController.ensurePreloadPlayer")
        inject = (
            anchor
            + "\n"
            + "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mSourceFactory:Lcom/newtube/mobile/player/Media3SourceFactory;\n\n"
            + "    if-eqz v1, :cond_ab_pbw_skip\n\n"
            + "    invoke-virtual {v1}, Lcom/newtube/mobile/player/Media3SourceFactory;->getBandwidthMeter()Landroidx/media3/exoplayer/upstream/BandwidthMeter;\n\n"
            + "    move-result-object v1\n\n"
            + "    if-eqz v1, :cond_ab_pbw_skip\n\n"
            + "    invoke-virtual {v0, v1}, Landroidx/media3/exoplayer/ExoPlayer$Builder;->setBandwidthMeter(Landroidx/media3/exoplayer/upstream/BandwidthMeter;)Landroidx/media3/exoplayer/ExoPlayer$Builder;\n\n"
            + "    move-result-object v0\n\n"
            + "    :cond_ab_pbw_skip\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(shorts_path, "private ensurePreloadPlayer()V", tx_ensure_preload_player)

    def tx_load_control(body):
        if "    .locals 5\n" not in body:
            raise RuntimeError("Could not find .locals 5 in ShortsFeedController.createShortsLoadControl")
        anchor = (
            "    const/16 v1, 0x2710\n\n"
            "    const/16 v2, 0x4e20\n\n"
            "    const/16 v3, 0x1f4\n\n"
            "    const/16 v4, 0x3e8\n\n"
            "    invoke-virtual {v0, v1, v2, v3, v4}, Landroidx/media3/exoplayer/DefaultLoadControl$Builder;->setBufferDurationsMs(IIII)Landroidx/media3/exoplayer/DefaultLoadControl$Builder;\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique buffer anchor in ShortsFeedController.createShortsLoadControl")
        body = body.replace("    .locals 5\n", "    .locals 6\n", 1)
        inject = (
            "    const/16 v1, 0x2710\n\n"
            "    const/16 v5, 0x9c4\n\n"
            "    invoke-static {v1, v5}, Lcom/newtube/mobile/ui/common/ShortsHelper;->shortsBufferMs(II)I\n\n"
            "    move-result v1\n\n"
            "    const/16 v2, 0x4e20\n\n"
            "    const/16 v5, 0x1770\n\n"
            "    invoke-static {v2, v5}, Lcom/newtube/mobile/ui/common/ShortsHelper;->shortsBufferMs(II)I\n\n"
            "    move-result v2\n\n"
            "    const/16 v3, 0x1f4\n\n"
            "    const/16 v5, 0x190\n\n"
            "    invoke-static {v3, v5}, Lcom/newtube/mobile/ui/common/ShortsHelper;->shortsBufferMs(II)I\n\n"
            "    move-result v3\n\n"
            "    const/16 v4, 0x3e8\n\n"
            "    const/16 v5, 0x320\n\n"
            "    invoke-static {v4, v5}, Lcom/newtube/mobile/ui/common/ShortsHelper;->shortsBufferMs(II)I\n\n"
            "    move-result v4\n\n"
            "    invoke-virtual {v0, v1, v2, v3, v4}, Landroidx/media3/exoplayer/DefaultLoadControl$Builder;->setBufferDurationsMs(IIII)Landroidx/media3/exoplayer/DefaultLoadControl$Builder;\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(shorts_path, "private static createShortsLoadControl()Landroidx/media3/exoplayer/LoadControl;", tx_load_control)

    def tx_bind_playback(body):
        anchor = (
            "    :goto_1\n"
            "    invoke-direct {p0, v1, v2}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->fetchMetadataIfNeeded(Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;Lcom/newtube/mobile/ui/browse/ShortsFeedController$ShortViewHolder;)V\n\n"
            "    .line 1523\n"
            "    invoke-direct {p0, p1}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->preloadAdjacentShorts(I)V\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique preloadAdjacentShorts anchor in ShortsFeedController.bindPlaybackToPosition")
        inject = (
            "    :goto_1\n"
            "    invoke-direct {p0, v1, v2}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->fetchMetadataIfNeeded(Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;Lcom/newtube/mobile/ui/browse/ShortsFeedController$ShortViewHolder;)V\n\n"
            "    .line 1523\n"
            '    const-string v3, "bind"\n\n'
            "    invoke-virtual {p0, v3}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->tubrMaybePreloadNextShort(Ljava/lang/String;)V\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(shorts_path, "private bindPlaybackToPosition(I)V", tx_bind_playback)

    def tx_preload_adjacent(body):
        anchor = (
            "    :goto_0\n"
            "    add-int/lit8 v1, p1, 0x2\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique lookaheadPos anchor in ShortsFeedController.preloadAdjacentShorts")
        inject = (
            "    :goto_0\n"
            "    return-void\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(shorts_path, "private preloadAdjacentShorts(I)V", tx_preload_adjacent)

    browse_path = find_single(unpacked, "com/liskovsoft/youtubeapi/browse/v2/BrowseService2.smali")

    def tx_shorts_web(body):
        anchor_first = (
            "    :cond_0\n"
            "    if-eqz p1, :cond_1\n"
        )
        if body.count(anchor_first) != 1:
            raise RuntimeError("Could not find unique :cond_0 anchor in BrowseService2.getShortsWeb")
        inject_first = (
            "    :cond_0\n"
            "    if-nez v4, :cond_ab_have_group\n\n"
            "    new-instance v6, Ljava/util/ArrayList;\n\n"
            "    const/4 v7, 0x1\n\n"
            "    invoke-direct {v6, v7}, Ljava/util/ArrayList;-><init>(I)V\n\n"
            "    new-instance v7, Lcom/liskovsoft/youtubeapi/common/models/impl/mediaitem/ShortsMediaItem;\n\n"
            "    invoke-direct {v7, v2, v1}, Lcom/liskovsoft/youtubeapi/common/models/impl/mediaitem/ShortsMediaItem;-><init>(Lcom/liskovsoft/youtubeapi/browse/v2/gen/ReelWatchEndpoint;Lcom/liskovsoft/youtubeapi/browse/v2/gen/ReelResult;)V\n\n"
            "    invoke-interface {v6, v7}, Ljava/util/List;->add(Ljava/lang/Object;)Z\n\n"
            "    invoke-static {v1}, Lcom/liskovsoft/youtubeapi/browse/v2/gen/BrowseHelperKt;->getContinuationToken(Lcom/liskovsoft/youtubeapi/browse/v2/gen/ReelResult;)Ljava/lang/String;\n\n"
            "    move-result-object v7\n\n"
            "    sget-object v4, Lcom/liskovsoft/youtubeapi/common/models/impl/mediagroup/MediaGroupOptions;->Companion:Lcom/liskovsoft/youtubeapi/common/models/impl/mediagroup/MediaGroupOptions$Companion;\n\n"
            "    const/16 v3, 0xf\n\n"
            "    const/4 v0, 0x2\n\n"
            "    invoke-static {v4, v3, v2, v0, v2}, Lcom/liskovsoft/youtubeapi/common/models/impl/mediagroup/MediaGroupOptions$Companion;->create$default(Lcom/liskovsoft/youtubeapi/common/models/impl/mediagroup/MediaGroupOptions$Companion;ILjava/lang/String;ILjava/lang/Object;)Lcom/liskovsoft/youtubeapi/common/models/impl/mediagroup/MediaGroupOptions;\n\n"
            "    move-result-object v3\n\n"
            "    new-instance v4, Lcom/liskovsoft/youtubeapi/common/models/impl/mediagroup/ShortsMediaGroup;\n\n"
            "    invoke-direct {v4, v6, v7, v3}, Lcom/liskovsoft/youtubeapi/common/models/impl/mediagroup/ShortsMediaGroup;-><init>(Ljava/util/List;Ljava/lang/String;Lcom/liskovsoft/youtubeapi/common/models/impl/mediagroup/MediaGroupOptions;)V\n\n"
            "    :cond_ab_have_group\n"
            "    if-eqz p1, :cond_1\n"
        )
        body = body.replace(anchor_first, inject_first, 1)

        anchor = (
            "    if-eqz p1, :cond_1\n\n"
            "    .line 216\n"
            "    invoke-direct {p0}, Lcom/liskovsoft/youtubeapi/browse/v2/BrowseService2;->getSubscribedShortsWeb()Ljava/util/List;\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique getSubscribedShortsWeb anchor in BrowseService2.getShortsWeb")
        inject = (
            "    if-eqz p1, :cond_1\n\n"
            "    invoke-static {}, Lcom/newtube/mobile/ui/common/ShortsHelper;->shouldSkipExtraShortsCalls()Z\n\n"
            "    move-result v2\n\n"
            "    if-nez v2, :cond_1\n\n"
            "    .line 216\n"
            "    invoke-direct {p0}, Lcom/liskovsoft/youtubeapi/browse/v2/BrowseService2;->getSubscribedShortsWeb()Ljava/util/List;\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(browse_path, "private final getShortsWeb(Z)Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;", tx_shorts_web)

    def tx_build_media_source(_body):
        return (
            "    .locals 9\n"
            '    .param p1, "formatInfo"    # Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;\n\n'
            "    const/4 v8, 0x0\n\n"
            "    if-eqz p1, :cond_ab_ms_null\n\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mSourceFactory:Lcom/newtube/mobile/player/Media3SourceFactory;\n\n"
            "    if-eqz v0, :cond_ab_ms_null\n\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->getVideoId()Ljava/lang/String;\n\n"
            "    move-result-object v0\n\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->containsDashFormats()Z\n\n"
            "    move-result v1\n\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->containsSabrFormats()Z\n\n"
            "    move-result v2\n\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->containsHlsUrl()Z\n\n"
            "    move-result v3\n\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->containsUrlFormats()Z\n\n"
            "    move-result v4\n\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->isUnplayable()Z\n\n"
            "    move-result v5\n\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->isBotCheckRequired()Z\n\n"
            "    move-result v6\n\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->getPlayabilityReason()Ljava/lang/String;\n\n"
            "    move-result-object v7\n\n"
            "    invoke-static/range {v0 .. v7}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logFormatInfo(Ljava/lang/String;ZZZZZZLjava/lang/String;)V\n\n"
            # (1) Preferred SABR
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mActivity:Landroidx/fragment/app/FragmentActivity;\n\n"
            "    invoke-static {v1}, Lcom/newtube/mobile/player/SabrSourcePreference;->isPreferred(Landroid/content/Context;)Z\n\n"
            "    move-result v1\n\n"
            "    if-eqz v1, :cond_ab_try_dash\n\n"
            "    invoke-static {p1}, Lcom/newtube/mobile/player/SabrFormatAdapter;->eligible(Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;)Z\n\n"
            "    move-result v1\n\n"
            "    if-eqz v1, :cond_ab_try_dash\n\n"
            "    :try_start_ab_sabr_pref\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mSourceFactory:Lcom/newtube/mobile/player/Media3SourceFactory;\n\n"
            "    invoke-virtual {v1, p1}, Lcom/newtube/mobile/player/Media3SourceFactory;->fromSabrFormatInfo(Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;)Landroidx/media3/exoplayer/source/MediaSource;\n\n"
            "    move-result-object v1\n"
            "    :try_end_ab_sabr_pref\n"
            "    .catch Ljava/lang/Throwable; {:try_start_ab_sabr_pref .. :try_end_ab_sabr_pref} :catch_ab_sabr_pref\n\n"
            "    if-eqz v1, :cond_ab_try_dash\n\n"
            '    const-string v2, "sabr-pref"\n\n'
            "    invoke-static {v0, v2}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logSourceBuilt(Ljava/lang/String;Ljava/lang/String;)V\n\n"
            "    return-object v1\n\n"
            "    :catch_ab_sabr_pref\n"
            "    move-exception v1\n\n"
            '    const-string v2, "build_sabr_pref"\n\n'
            "    invoke-static {v2, v0, v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logError(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Throwable;)V\n\n"
            # (2) DASH
            "    :cond_ab_try_dash\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->containsDashFormats()Z\n\n"
            "    move-result v1\n\n"
            "    if-eqz v1, :cond_ab_try_sabr\n\n"
            "    :try_start_ab_dash\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mSourceFactory:Lcom/newtube/mobile/player/Media3SourceFactory;\n\n"
            "    invoke-virtual {v1, p1}, Lcom/newtube/mobile/player/Media3SourceFactory;->fromDashFormatInfo(Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;)Landroidx/media3/exoplayer/source/MediaSource;\n\n"
            "    move-result-object v1\n"
            "    :try_end_ab_dash\n"
            "    .catch Ljava/lang/Throwable; {:try_start_ab_dash .. :try_end_ab_dash} :catch_ab_dash\n\n"
            "    if-eqz v1, :cond_ab_try_sabr\n\n"
            '    const-string v2, "dash"\n\n'
            "    invoke-static {v0, v2}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logSourceBuilt(Ljava/lang/String;Ljava/lang/String;)V\n\n"
            "    return-object v1\n\n"
            "    :catch_ab_dash\n"
            "    move-exception v1\n\n"
            '    const-string v2, "build_dash"\n\n'
            "    invoke-static {v2, v0, v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logError(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Throwable;)V\n\n"
            # (3) SABR fallback
            "    :cond_ab_try_sabr\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->containsSabrFormats()Z\n\n"
            "    move-result v1\n\n"
            "    if-eqz v1, :cond_ab_try_dash_url\n\n"
            "    :try_start_ab_sabr\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mSourceFactory:Lcom/newtube/mobile/player/Media3SourceFactory;\n\n"
            "    invoke-virtual {v1, p1}, Lcom/newtube/mobile/player/Media3SourceFactory;->fromSabrFormatInfo(Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;)Landroidx/media3/exoplayer/source/MediaSource;\n\n"
            "    move-result-object v1\n"
            "    :try_end_ab_sabr\n"
            "    .catch Ljava/lang/Throwable; {:try_start_ab_sabr .. :try_end_ab_sabr} :catch_ab_sabr\n\n"
            "    if-eqz v1, :cond_ab_try_dash_url\n\n"
            '    const-string v2, "sabr"\n\n'
            "    invoke-static {v0, v2}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logSourceBuilt(Ljava/lang/String;Ljava/lang/String;)V\n\n"
            "    return-object v1\n\n"
            "    :catch_ab_sabr\n"
            "    move-exception v1\n\n"
            '    const-string v2, "build_sabr"\n\n'
            "    invoke-static {v2, v0, v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logError(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Throwable;)V\n\n"
            # (4) DASH URL manifest fallback
            "    :cond_ab_try_dash_url\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->containsDashUrl()Z\n\n"
            "    move-result v1\n\n"
            "    if-eqz v1, :cond_ab_try_hls\n\n"
            "    :try_start_ab_dash_url\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mSourceFactory:Lcom/newtube/mobile/player/Media3SourceFactory;\n\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->getDashManifestUrl()Ljava/lang/String;\n\n"
            "    move-result-object v2\n\n"
            "    invoke-virtual {v1, v2}, Lcom/newtube/mobile/player/Media3SourceFactory;->fromDashManifestUrl(Ljava/lang/String;)Landroidx/media3/exoplayer/source/MediaSource;\n\n"
            "    move-result-object v2\n\n"
            "    invoke-virtual {v1, v2, p1}, Lcom/newtube/mobile/player/Media3SourceFactory;->withSubtitles(Landroidx/media3/exoplayer/source/MediaSource;Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;)Landroidx/media3/exoplayer/source/MediaSource;\n\n"
            "    move-result-object v1\n"
            "    :try_end_ab_dash_url\n"
            "    .catch Ljava/lang/Throwable; {:try_start_ab_dash_url .. :try_end_ab_dash_url} :catch_ab_dash_url\n\n"
            "    if-eqz v1, :cond_ab_try_hls\n\n"
            '    const-string v2, "dash-url"\n\n'
            "    invoke-static {v0, v2}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logSourceBuilt(Ljava/lang/String;Ljava/lang/String;)V\n\n"
            "    return-object v1\n\n"
            "    :catch_ab_dash_url\n"
            "    move-exception v1\n\n"
            '    const-string v2, "build_dash_url"\n\n'
            "    invoke-static {v2, v0, v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logError(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Throwable;)V\n\n"
            # (5) HLS fallback
            "    :cond_ab_try_hls\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->containsHlsUrl()Z\n\n"
            "    move-result v1\n\n"
            "    if-eqz v1, :cond_ab_try_url\n\n"
            "    :try_start_ab_hls\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mSourceFactory:Lcom/newtube/mobile/player/Media3SourceFactory;\n\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->getHlsManifestUrl()Ljava/lang/String;\n\n"
            "    move-result-object v2\n\n"
            "    invoke-virtual {v1, v2}, Lcom/newtube/mobile/player/Media3SourceFactory;->fromHlsPlaylist(Ljava/lang/String;)Landroidx/media3/exoplayer/source/MediaSource;\n\n"
            "    move-result-object v2\n\n"
            "    invoke-virtual {v1, v2, p1}, Lcom/newtube/mobile/player/Media3SourceFactory;->withSubtitles(Landroidx/media3/exoplayer/source/MediaSource;Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;)Landroidx/media3/exoplayer/source/MediaSource;\n\n"
            "    move-result-object v1\n"
            "    :try_end_ab_hls\n"
            "    .catch Ljava/lang/Throwable; {:try_start_ab_hls .. :try_end_ab_hls} :catch_ab_hls\n\n"
            "    if-eqz v1, :cond_ab_try_url\n\n"
            '    const-string v2, "hls"\n\n'
            "    invoke-static {v0, v2}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logSourceBuilt(Ljava/lang/String;Ljava/lang/String;)V\n\n"
            "    return-object v1\n\n"
            "    :catch_ab_hls\n"
            "    move-exception v1\n\n"
            '    const-string v2, "build_hls"\n\n'
            "    invoke-static {v2, v0, v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logError(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Throwable;)V\n\n"
            # (6) URL list fallback
            "    :cond_ab_try_url\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->containsUrlFormats()Z\n\n"
            "    move-result v1\n\n"
            "    if-eqz v1, :cond_ab_ms_none\n\n"
            "    :try_start_ab_url\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mSourceFactory:Lcom/newtube/mobile/player/Media3SourceFactory;\n\n"
            "    invoke-interface {p1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;->createUrlList()Ljava/util/List;\n\n"
            "    move-result-object v2\n\n"
            "    invoke-virtual {v1, v2}, Lcom/newtube/mobile/player/Media3SourceFactory;->fromUrlList(Ljava/util/List;)Landroidx/media3/exoplayer/source/MediaSource;\n\n"
            "    move-result-object v2\n\n"
            "    invoke-virtual {v1, v2, p1}, Lcom/newtube/mobile/player/Media3SourceFactory;->withSubtitles(Landroidx/media3/exoplayer/source/MediaSource;Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;)Landroidx/media3/exoplayer/source/MediaSource;\n\n"
            "    move-result-object v1\n"
            "    :try_end_ab_url\n"
            "    .catch Ljava/lang/Throwable; {:try_start_ab_url .. :try_end_ab_url} :catch_ab_url\n\n"
            "    if-eqz v1, :cond_ab_ms_none\n\n"
            '    const-string v2, "url"\n\n'
            "    invoke-static {v0, v2}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logSourceBuilt(Ljava/lang/String;Ljava/lang/String;)V\n\n"
            "    return-object v1\n\n"
            "    :catch_ab_url\n"
            "    move-exception v1\n\n"
            '    const-string v2, "build_url"\n\n'
            "    invoke-static {v2, v0, v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logError(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Throwable;)V\n\n"
            # (7) None
            "    :cond_ab_ms_none\n"
            '    const-string v2, "none"\n\n'
            "    invoke-static {v0, v2}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logSourceBuilt(Ljava/lang/String;Ljava/lang/String;)V\n\n"
            "    :cond_ab_ms_null\n"
            "    return-object v8\n"
        )

    replace_method_region(
        shorts_path,
        "private buildMediaSource(Lcom/liskovsoft/mediaserviceinterfaces/data/MediaItemFormatInfo;)Landroidx/media3/exoplayer/source/MediaSource;",
        tx_build_media_source,
    )

    def tx_get_shorts(_body):
        return (
            "    .locals 2\n\n"
            "    invoke-static {}, Lcom/newtube/mobile/ui/common/ShortsHelper;->shouldSkipExtraShortsCalls()Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_ab_normal\n\n"
            # Anti-block ON: web(false) -> web(true) -> tv
            "    const/4 v0, 0x0\n\n"
            "    invoke-direct {p0, v0}, Lcom/liskovsoft/youtubeapi/browse/v2/BrowseService2;->getShortsWeb(Z)Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;\n\n"
            "    move-result-object v0\n\n"
            "    if-eqz v0, :cond_ab_try_auth\n\n"
            "    invoke-interface {v0}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;->getMediaItems()Ljava/util/List;\n\n"
            "    move-result-object v1\n\n"
            "    invoke-static {v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->hasNonEmptyItems(Ljava/util/List;)Z\n\n"
            "    move-result v1\n\n"
            "    if-eqz v1, :cond_ab_try_auth\n\n"
            "    return-object v0\n\n"
            "    :cond_ab_try_auth\n"
            "    const/4 v0, 0x1\n\n"
            "    invoke-direct {p0, v0}, Lcom/liskovsoft/youtubeapi/browse/v2/BrowseService2;->getShortsWeb(Z)Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;\n\n"
            "    move-result-object v0\n\n"
            "    if-eqz v0, :cond_ab_try_tv_last\n\n"
            "    invoke-interface {v0}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;->getMediaItems()Ljava/util/List;\n\n"
            "    move-result-object v1\n\n"
            "    invoke-static {v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->hasNonEmptyItems(Ljava/util/List;)Z\n\n"
            "    move-result v1\n\n"
            "    if-eqz v1, :cond_ab_try_tv_last\n\n"
            "    return-object v0\n\n"
            "    :cond_ab_try_tv_last\n"
            "    invoke-direct {p0}, Lcom/liskovsoft/youtubeapi/browse/v2/BrowseService2;->getShortsTV()Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;\n\n"
            "    move-result-object v0\n\n"
            "    return-object v0\n\n"
            # Anti-block OFF: tv -> web(false) -> web(true)
            "    :cond_ab_normal\n"
            "    invoke-direct {p0}, Lcom/liskovsoft/youtubeapi/browse/v2/BrowseService2;->getShortsTV()Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;\n\n"
            "    move-result-object v0\n\n"
            "    if-eqz v0, :cond_ab_norm_web0\n\n"
            "    invoke-interface {v0}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;->getMediaItems()Ljava/util/List;\n\n"
            "    move-result-object v1\n\n"
            "    invoke-static {v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->hasNonEmptyItems(Ljava/util/List;)Z\n\n"
            "    move-result v1\n\n"
            "    if-eqz v1, :cond_ab_norm_web0\n\n"
            "    return-object v0\n\n"
            "    :cond_ab_norm_web0\n"
            "    const/4 v0, 0x0\n\n"
            "    invoke-direct {p0, v0}, Lcom/liskovsoft/youtubeapi/browse/v2/BrowseService2;->getShortsWeb(Z)Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;\n\n"
            "    move-result-object v0\n\n"
            "    if-eqz v0, :cond_ab_norm_web1\n\n"
            "    invoke-interface {v0}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;->getMediaItems()Ljava/util/List;\n\n"
            "    move-result-object v1\n\n"
            "    invoke-static {v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->hasNonEmptyItems(Ljava/util/List;)Z\n\n"
            "    move-result v1\n\n"
            "    if-eqz v1, :cond_ab_norm_web1\n\n"
            "    return-object v0\n\n"
            "    :cond_ab_norm_web1\n"
            "    const/4 v0, 0x1\n\n"
            "    invoke-direct {p0, v0}, Lcom/liskovsoft/youtubeapi/browse/v2/BrowseService2;->getShortsWeb(Z)Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;\n\n"
            "    move-result-object v0\n\n"
            "    return-object v0\n"
        )

    replace_method_region(
        browse_path,
        "public final getShorts()Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;",
        tx_get_shorts,
    )

    def tx_get_shorts2(_body):
        return (
            "    .locals 2\n\n"
            "    const/4 v0, 0x0\n\n"
            "    invoke-direct {p0, v0}, Lcom/liskovsoft/youtubeapi/browse/v2/BrowseService2;->getShortsWeb(Z)Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;\n\n"
            "    move-result-object v0\n\n"
            "    if-eqz v0, :cond_ab_s2_auth\n\n"
            "    invoke-interface {v0}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;->getMediaItems()Ljava/util/List;\n\n"
            "    move-result-object v1\n\n"
            "    invoke-static {v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->hasNonEmptyItems(Ljava/util/List;)Z\n\n"
            "    move-result v1\n\n"
            "    if-eqz v1, :cond_ab_s2_auth\n\n"
            "    return-object v0\n\n"
            "    :cond_ab_s2_auth\n"
            "    const/4 v0, 0x1\n\n"
            "    invoke-direct {p0, v0}, Lcom/liskovsoft/youtubeapi/browse/v2/BrowseService2;->getShortsWeb(Z)Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;\n\n"
            "    move-result-object v0\n\n"
            "    return-object v0\n"
        )

    replace_method_region(
        browse_path,
        "public final getShorts2()Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;",
        tx_get_shorts2,
    )

    def tx_continue_shorts_web(body):
        if "    .locals 16\n" not in body:
            raise RuntimeError("Could not find .locals 16 in BrowseService2.continueShortsWeb")
        anchor = (
            "    :goto_2\n"
            "    if-eqz v14, :cond_4\n\n"
            "    invoke-virtual {v12}, Lcom/liskovsoft/youtubeapi/browse/v2/gen/ReelWatchEndpoint;->getParams()Ljava/lang/String;\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique getParams anchor in BrowseService2.continueShortsWeb")
        body = body.replace("    .locals 16\n", "    .locals 19\n", 1)
        inject = (
            "    :goto_2\n"
            "    if-eqz v14, :cond_4\n\n"
            "    invoke-static {}, Lcom/newtube/mobile/ui/common/ShortsHelper;->shouldSkipExtraShortsCalls()Z\n\n"
            "    move-result v14\n\n"
            "    if-eqz v14, :cond_ab_fetch_reel_detail\n\n"
            "    new-instance v13, Lcom/liskovsoft/youtubeapi/browse/v2/gen/ReelResult;\n\n"
            "    const/4 v14, 0x0\n\n"
            "    const/4 v15, 0x0\n\n"
            "    const/16 v16, 0x0\n\n"
            "    const/16 v17, 0x0\n\n"
            "    const/16 v18, 0x0\n\n"
            "    invoke-direct/range {v13 .. v18}, Lcom/liskovsoft/youtubeapi/browse/v2/gen/ReelResult;-><init>(Lcom/liskovsoft/youtubeapi/browse/v2/gen/ReelResult$ReplacementEndpoint;Lcom/liskovsoft/youtubeapi/browse/v2/gen/ReelResult$Overlay;Ljava/lang/String;Lcom/liskovsoft/youtubeapi/browse/v2/gen/NavigationEndpoint;Ljava/util/List;)V\n\n"
            "    new-instance v14, Lcom/liskovsoft/youtubeapi/common/models/impl/mediaitem/ShortsMediaItem;\n\n"
            "    invoke-direct {v14, v12, v13}, Lcom/liskovsoft/youtubeapi/common/models/impl/mediaitem/ShortsMediaItem;-><init>(Lcom/liskovsoft/youtubeapi/browse/v2/gen/ReelWatchEndpoint;Lcom/liskovsoft/youtubeapi/browse/v2/gen/ReelResult;)V\n\n"
            "    invoke-interface {v7, v14}, Ljava/util/List;->add(Ljava/lang/Object;)Z\n\n"
            "    goto :cond_4\n\n"
            "    :cond_ab_fetch_reel_detail\n"
            "    invoke-virtual {v12}, Lcom/liskovsoft/youtubeapi/browse/v2/gen/ReelWatchEndpoint;->getParams()Ljava/lang/String;\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(
        browse_path,
        "private final continueShortsWeb(Ljava/lang/String;Z)Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;",
        tx_continue_shorts_web,
    )

    content_service_path = find_single(unpacked, "com/liskovsoft/youtubeapi/service/YouTubeContentService.smali")

    def tx_get_shorts_observe(body):
        if "    .locals 2\n" not in body:
            raise RuntimeError("Could not find .locals 2 in YouTubeContentService.lambda$getShortsObserve$0")
        anchor = (
            "    invoke-virtual {v1}, Lcom/liskovsoft/youtubeapi/browse/v2/BrowseService2;->getShorts2()Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;\n\n"
            "    move-result-object v1\n\n"
            "    invoke-direct {p0, p1, v1}, Lcom/liskovsoft/youtubeapi/service/YouTubeContentService;->emitGroup(Lio/reactivex/rxjava3/core/ObservableEmitter;Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;)V\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique getShorts2 anchor in YouTubeContentService.lambda$getShortsObserve$0")
        body = body.replace("    .locals 2\n", "    .locals 3\n", 1)
        inject = (
            "    invoke-virtual {v1}, Lcom/liskovsoft/youtubeapi/browse/v2/BrowseService2;->getShorts2()Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;\n\n"
            "    move-result-object v1\n\n"
            "    if-eqz v0, :cond_ab_chk_v1\n\n"
            "    invoke-interface {v0}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;->getMediaItems()Ljava/util/List;\n\n"
            "    move-result-object v2\n\n"
            "    invoke-static {v2}, Lcom/newtube/mobile/ui/common/ShortsHelper;->hasNonEmptyItems(Ljava/util/List;)Z\n\n"
            "    move-result v2\n\n"
            "    if-eqz v2, :cond_ab_chk_v1\n\n"
            "    goto :cond_ab_emit_v1\n\n"
            "    :cond_ab_chk_v1\n"
            "    if-eqz v1, :cond_ab_emit_err\n\n"
            "    invoke-interface {v1}, Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;->getMediaItems()Ljava/util/List;\n\n"
            "    move-result-object v2\n\n"
            "    invoke-static {v2}, Lcom/newtube/mobile/ui/common/ShortsHelper;->hasNonEmptyItems(Ljava/util/List;)Z\n\n"
            "    move-result v2\n\n"
            "    if-eqz v2, :cond_ab_emit_err\n\n"
            "    goto :cond_ab_emit_v1\n\n"
            "    :cond_ab_emit_err\n"
            '    const-string v0, "observe_empty"\n\n'
            "    const/4 v1, 0x0\n\n"
            '    const-string v2, "empty"\n\n'
            "    invoke-static {v0, v1, v2}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logFeed(Ljava/lang/String;ILjava/lang/String;)V\n\n"
            '    const-string v0, "Shorts feed returned empty"\n\n'
            "    invoke-static {p1, v0}, Lcom/liskovsoft/sharedutils/rx/RxHelper;->onError(Lio/reactivex/rxjava3/core/ObservableEmitter;Ljava/lang/String;)V\n\n"
            "    return-void\n\n"
            "    :cond_ab_emit_v1\n"
            "    invoke-direct {p0, p1, v1}, Lcom/liskovsoft/youtubeapi/service/YouTubeContentService;->emitGroup(Lio/reactivex/rxjava3/core/ObservableEmitter;Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;)V\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(
        content_service_path,
        "private synthetic lambda$getShortsObserve$0(Lio/reactivex/rxjava3/core/ObservableEmitter;)V",
        tx_get_shorts_observe,
    )

    def tx_show_deadlock(body):
        anchor = "    invoke-direct {p0}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->syncDownloadedShortsInNormalFeed()V\n"
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique syncDownloadedShortsInNormalFeed anchor in ShortsFeedController.show")
        inject = (
            anchor + "\n"
            "    iget-boolean v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mLoadingFeed:Z\n\n"
            "    if-eqz v1, :cond_ab_show_not_stuck\n\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mFeedDisposable:Lio/reactivex/rxjava3/disposables/Disposable;\n\n"
            "    if-eqz v1, :cond_ab_show_reset_loading\n\n"
            "    invoke-interface {v1}, Lio/reactivex/rxjava3/disposables/Disposable;->isDisposed()Z\n\n"
            "    move-result v1\n\n"
            "    if-eqz v1, :cond_ab_show_not_stuck\n\n"
            "    :cond_ab_show_reset_loading\n"
            "    iput-boolean v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mLoadingFeed:Z\n\n"
            "    :cond_ab_show_not_stuck\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(shorts_path, "public show()V", tx_show_deadlock)

    def tx_load_more_deadlock(body):
        anchor = "    iget-boolean v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mLoadingFeed:Z\n"
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique mLoadingFeed anchor in ShortsFeedController.loadMoreShorts")
        inject = (
            "    iget-boolean v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mLoadingFeed:Z\n\n"
            "    if-eqz v0, :cond_ab_more_not_stuck\n\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mFeedDisposable:Lio/reactivex/rxjava3/disposables/Disposable;\n\n"
            "    if-eqz v0, :cond_ab_more_reset_loading\n\n"
            "    invoke-interface {v0}, Lio/reactivex/rxjava3/disposables/Disposable;->isDisposed()Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_ab_more_not_stuck\n\n"
            "    :cond_ab_more_reset_loading\n"
            "    const/4 v0, 0x0\n\n"
            "    iput-boolean v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mLoadingFeed:Z\n\n"
            "    :cond_ab_more_not_stuck\n"
            "    iget-boolean v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mLoadingFeed:Z\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(shorts_path, "private loadMoreShorts()V", tx_load_more_deadlock)

    def tx_append_shorts_group(body):
        anchor = "    if-lez v1, :cond_6\n"
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique if-lez v1 anchor in ShortsFeedController.appendShortsGroup")
        inject = (
            "    if-lez v1, :cond_6\n\n"
            "    invoke-static {}, Lcom/newtube/mobile/ui/common/ShortsHelper;->clearShortsFeedRetry()V\n\n"
            '    const-string v2, "append"\n\n'
            "    const/4 v3, 0x0\n\n"
            "    invoke-static {v2, v1, v3}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logFeed(Ljava/lang/String;ILjava/lang/String;)V\n"
        )
        body = body.replace(anchor, inject, 1)

        preload_anchor = (
            "    iget v2, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mCurrentPosition:I\n\n"
            "    invoke-direct {p0, v2}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->preloadAdjacentShorts(I)V\n"
        )
        if body.count(preload_anchor) != 1:
            raise RuntimeError("Could not find unique preloadAdjacentShorts anchor in ShortsFeedController.appendShortsGroup")
        preload_inject = (
            '    const-string v2, "append"\n\n'
            "    invoke-virtual {p0, v2}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->tubrMaybePreloadNextShort(Ljava/lang/String;)V\n"
        )
        return body.replace(preload_anchor, preload_inject, 1)

    replace_method_region(
        shorts_path,
        "private appendShortsGroup(Lcom/liskovsoft/mediaserviceinterfaces/data/MediaGroup;)V",
        tx_append_shorts_group,
    )

    with open(shorts_path, "r", encoding="utf-8") as f:
        shorts_text = f.read()
    extra_methods = ""
    if ".method public tubrRecoverActiveShort(" not in shorts_text:
        extra_methods += (
            "\n\n.method public tubrRecoverActiveShort(Ljava/lang/String;Ljava/lang/Throwable;)V\n"
            "    .locals 5\n"
            '    .param p1, "stage"    # Ljava/lang/String;\n'
            '    .param p2, "err"    # Ljava/lang/Throwable;\n\n'
            "    iget-boolean v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mActive:Z\n\n"
            "    if-eqz v0, :cond_ab_rec_done\n\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mCurrentHolder:Lcom/newtube/mobile/ui/browse/ShortsFeedController$ShortViewHolder;\n\n"
            "    if-eqz v0, :cond_ab_rec_done\n\n"
            "    iget v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mCurrentPosition:I\n\n"
            "    if-ltz v0, :cond_ab_rec_done\n\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mVideos:Ljava/util/List;\n\n"
            "    invoke-interface {v1}, Ljava/util/List;->size()I\n\n"
            "    move-result v1\n\n"
            "    if-ge v0, v1, :cond_ab_rec_done\n\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mVideos:Ljava/util/List;\n\n"
            "    invoke-interface {v1, v0}, Ljava/util/List;->get(I)Ljava/lang/Object;\n\n"
            "    move-result-object v0\n\n"
            "    check-cast v0, Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;\n\n"
            "    if-eqz v0, :cond_ab_rec_done\n\n"
            "    iget-object v1, v0, Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;->videoId:Ljava/lang/String;\n\n"
            "    invoke-static {p1, v1, p2}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logError(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Throwable;)V\n\n"
            "    invoke-static {v1, p2}, Lcom/newtube/mobile/ui/common/ShortsHelper;->nextShortRetryAction(Ljava/lang/String;Ljava/lang/Throwable;)I\n\n"
            "    move-result v2\n\n"
            "    if-nez v2, :cond_ab_rec_retry\n\n"
            "    iget-object v3, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mCurrentHolder:Lcom/newtube/mobile/ui/browse/ShortsFeedController$ShortViewHolder;\n\n"
            "    if-eqz v3, :cond_ab_rec_done\n\n"
            "    iget-object v3, v3, Lcom/newtube/mobile/ui/browse/ShortsFeedController$ShortViewHolder;->buffering:Landroid/widget/ProgressBar;\n\n"
            "    if-eqz v3, :cond_ab_rec_done\n\n"
            "    const/16 v4, 0x8\n\n"
            "    invoke-virtual {v3, v4}, Landroid/view/View;->setVisibility(I)V\n\n"
            "    return-void\n\n"
            "    :cond_ab_rec_retry\n"
            "    iget-object v3, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mFormatCache:Landroid/util/LruCache;\n\n"
            "    if-eqz v3, :cond_ab_rec_evicted\n\n"
            "    if-eqz v1, :cond_ab_rec_evicted\n\n"
            "    invoke-virtual {v3, v1}, Landroid/util/LruCache;->remove(Ljava/lang/Object;)Ljava/lang/Object;\n\n"
            "    :cond_ab_rec_evicted\n"
            "    :try_start_ab_inv\n"
            "    invoke-static {}, Lcom/liskovsoft/youtubeapi/service/YouTubeServiceManager;->instance()Lcom/liskovsoft/mediaserviceinterfaces/ServiceManager;\n\n"
            "    move-result-object v3\n\n"
            "    invoke-interface {v3}, Lcom/liskovsoft/mediaserviceinterfaces/ServiceManager;->invalidateCache()V\n"
            "    :try_end_ab_inv\n"
            "    .catch Ljava/lang/Throwable; {:try_start_ab_inv .. :try_end_ab_inv} :catch_ab_inv\n\n"
            "    :catch_ab_inv\n"
            "    :try_start_ab_anchor\n"
            "    invoke-static {}, Lcom/liskovsoft/youtubeapi/videoinfo/V2/VideoInfoService;->instance()Lcom/liskovsoft/youtubeapi/videoinfo/V2/VideoInfoService;\n\n"
            "    move-result-object v3\n\n"
            "    invoke-virtual {v3, v1}, Lcom/liskovsoft/youtubeapi/videoinfo/V2/VideoInfoService;->anchorRouteToVideo(Ljava/lang/String;)V\n"
            "    :try_end_ab_anchor\n"
            "    .catch Ljava/lang/Throwable; {:try_start_ab_anchor .. :try_end_ab_anchor} :catch_ab_anchor\n\n"
            "    :catch_ab_anchor\n"
            "    const/4 v3, 0x1\n\n"
            "    if-ne v2, v3, :cond_ab_rec_action2\n\n"
            "    invoke-static {p2}, Lcom/newtube/mobile/ui/common/ShortsHelper;->isHttpForbidden(Ljava/lang/Throwable;)Z\n\n"
            "    move-result v3\n\n"
            "    if-eqz v3, :cond_ab_rec_evict_conn1\n\n"
            "    :try_start_ab_forb\n"
            "    invoke-static {}, Lcom/liskovsoft/youtubeapi/videoinfo/V2/VideoInfoService;->instance()Lcom/liskovsoft/youtubeapi/videoinfo/V2/VideoInfoService;\n\n"
            "    move-result-object v3\n\n"
            "    invoke-virtual {v3}, Lcom/liskovsoft/youtubeapi/videoinfo/V2/VideoInfoService;->markCurrentPlaybackRouteForbidden()V\n"
            "    :try_end_ab_forb\n"
            "    .catch Ljava/lang/Throwable; {:try_start_ab_forb .. :try_end_ab_forb} :catch_ab_forb\n\n"
            "    :catch_ab_forb\n"
            "    goto :goto_ab_rec_reload\n\n"
            "    :cond_ab_rec_evict_conn1\n"
            "    :try_start_ab_evict1\n"
            "    invoke-static {}, Lcom/liskovsoft/sharedutils/okhttp/OkHttpManager;->evictConnections()V\n"
            "    :try_end_ab_evict1\n"
            "    .catch Ljava/lang/Throwable; {:try_start_ab_evict1 .. :try_end_ab_evict1} :catch_ab_evict1\n\n"
            "    :catch_ab_evict1\n"
            "    goto :goto_ab_rec_reload\n\n"
            "    :cond_ab_rec_action2\n"
            "    :try_start_ab_sw\n"
            "    invoke-static {}, Lcom/liskovsoft/youtubeapi/videoinfo/V2/VideoInfoService;->instance()Lcom/liskovsoft/youtubeapi/videoinfo/V2/VideoInfoService;\n\n"
            "    move-result-object v3\n\n"
            "    invoke-virtual {v3}, Lcom/liskovsoft/youtubeapi/videoinfo/V2/VideoInfoService;->switchNextFormat()V\n"
            "    :try_end_ab_sw\n"
            "    .catch Ljava/lang/Throwable; {:try_start_ab_sw .. :try_end_ab_sw} :catch_ab_sw\n\n"
            "    :catch_ab_sw\n"
            "    :try_start_ab_evict2\n"
            "    invoke-static {}, Lcom/liskovsoft/sharedutils/okhttp/OkHttpManager;->evictConnections()V\n"
            "    :try_end_ab_evict2\n"
            "    .catch Ljava/lang/Throwable; {:try_start_ab_evict2 .. :try_end_ab_evict2} :catch_ab_evict2\n\n"
            "    :catch_ab_evict2\n"
            "    :goto_ab_rec_reload\n"
            "    iget-object v3, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mCurrentHolder:Lcom/newtube/mobile/ui/browse/ShortsFeedController$ShortViewHolder;\n\n"
            "    iget-object v4, v3, Lcom/newtube/mobile/ui/browse/ShortsFeedController$ShortViewHolder;->buffering:Landroid/widget/ProgressBar;\n\n"
            "    if-eqz v4, :cond_ab_rec_start\n\n"
            "    const/4 v2, 0x0\n\n"
            "    invoke-virtual {v4, v2}, Landroid/view/View;->setVisibility(I)V\n\n"
            "    :cond_ab_rec_start\n"
            "    invoke-direct {p0, v0, v3}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->startFreshLoad(Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;Lcom/newtube/mobile/ui/browse/ShortsFeedController$ShortViewHolder;)V\n\n"
            "    :cond_ab_rec_done\n"
            "    return-void\n"
            ".end method\n"
        )
    if ".method public tubrMaybePreloadNextShort(" not in shorts_text:
        extra_methods += (
            "\n\n.method public tubrMaybePreloadNextShort(Ljava/lang/String;)V\n"
            "    .locals 4\n"
            '    .param p1, "reason"    # Ljava/lang/String;\n\n'
            "    iget-boolean v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mActive:Z\n\n"
            "    if-eqz v0, :cond_ab_pre_done\n\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mPlayer:Landroidx/media3/exoplayer/ExoPlayer;\n\n"
            "    if-eqz v0, :cond_ab_pre_done\n\n"
            "    iget v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mCurrentPosition:I\n\n"
            "    if-ltz v1, :cond_ab_pre_done\n\n"
            "    invoke-interface {v0}, Landroidx/media3/common/Player;->getPlaybackState()I\n\n"
            "    move-result v1\n\n"
            "    invoke-interface {v0}, Landroidx/media3/common/Player;->isLoading()Z\n\n"
            "    move-result v2\n\n"
            "    invoke-interface {v0}, Landroidx/media3/common/Player;->getBufferedPercentage()I\n\n"
            "    move-result v3\n\n"
            "    invoke-static {v1, v2, v3}, Lcom/newtube/mobile/ui/common/ShortsHelper;->shouldPreloadNextShort(IZI)Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_ab_pre_done\n\n"
            "    iget v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mCurrentPosition:I\n\n"
            "    invoke-static {v0, p1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logPreloadNext(ILjava/lang/String;)V\n\n"
            "    invoke-direct {p0, v0}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->preloadAdjacentShorts(I)V\n\n"
            "    :cond_ab_pre_done\n"
            "    return-void\n"
            ".end method\n"
        )
    if extra_methods:
        with open(shorts_path, "w", encoding="utf-8") as f:
            f.write(shorts_text + extra_methods)
        print("  [hooked] ShortsFeedController.smali :: added tubrRecoverActiveShort & tubrMaybePreloadNextShort")

    def tx_start_fresh_load(body):
        clear_anchor = (
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mPlayer:Landroidx/media3/exoplayer/ExoPlayer;\n\n"
            "    invoke-interface {v1}, Landroidx/media3/common/Player;->clearMediaItems()V\n"
        )
        if body.count(clear_anchor) != 1:
            raise RuntimeError("Could not find unique clearMediaItems anchor in ShortsFeedController.startFreshLoad")
        clear_inject = (
            clear_anchor + "\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mPreloadDisposable:Lio/reactivex/rxjava3/disposables/Disposable;\n\n"
            "    if-eqz v1, :cond_ab_no_predisp\n\n"
            "    :try_start_ab_predisp\n"
            "    invoke-interface {v1}, Lio/reactivex/rxjava3/disposables/Disposable;->isDisposed()Z\n\n"
            "    move-result v2\n\n"
            "    if-nez v2, :cond_ab_predisp_null\n\n"
            "    invoke-interface {v1}, Lio/reactivex/rxjava3/disposables/Disposable;->dispose()V\n"
            "    :try_end_ab_predisp\n"
            "    .catch Ljava/lang/Throwable; {:try_start_ab_predisp .. :try_end_ab_predisp} :catch_ab_predisp\n\n"
            "    :catch_ab_predisp\n"
            "    :cond_ab_predisp_null\n"
            "    const/4 v1, 0x0\n\n"
            "    iput-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mPreloadDisposable:Lio/reactivex/rxjava3/disposables/Disposable;\n\n"
            "    :cond_ab_no_predisp\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mPreloadPlayer:Landroidx/media3/exoplayer/ExoPlayer;\n\n"
            "    if-eqz v1, :cond_ab_no_preplayer\n\n"
            "    invoke-interface {v1}, Landroidx/media3/common/Player;->stop()V\n\n"
            "    invoke-interface {v1}, Landroidx/media3/common/Player;->clearMediaItems()V\n\n"
            "    :cond_ab_no_preplayer\n"
            "    const/4 v1, 0x0\n\n"
            "    iput-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mPreloadedVideoId:Ljava/lang/String;\n"
        )
        body = body.replace(clear_anchor, clear_inject, 1)

        anchor = (
            "    new-instance v5, Lcom/newtube/mobile/ui/browse/ShortsFeedController$$ExternalSyntheticLambda20;\n\n"
            "    invoke-direct {v5, p2}, Lcom/newtube/mobile/ui/browse/ShortsFeedController$$ExternalSyntheticLambda20;-><init>(Lcom/newtube/mobile/ui/browse/ShortsFeedController$ShortViewHolder;)V\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique ExternalSyntheticLambda20 anchor in ShortsFeedController.startFreshLoad")
        inject = (
            "    new-instance v5, Lcom/newtube/mobile/ui/browse/ShortsFeedController$$ExternalSyntheticLambda20;\n\n"
            "    invoke-direct {v5, p0}, Lcom/newtube/mobile/ui/browse/ShortsFeedController$$ExternalSyntheticLambda20;-><init>(Lcom/newtube/mobile/ui/browse/ShortsFeedController;)V\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(
        shorts_path,
        "private startFreshLoad(Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;Lcom/newtube/mobile/ui/browse/ShortsFeedController$ShortViewHolder;)V",
        tx_start_fresh_load,
    )

    lambda20_path = find_single(unpacked, "com/newtube/mobile/ui/browse/ShortsFeedController$$ExternalSyntheticLambda20.smali")
    lambda20_src = (
        ".class public final synthetic Lcom/newtube/mobile/ui/browse/ShortsFeedController$$ExternalSyntheticLambda20;\n"
        ".super Ljava/lang/Object;\n"
        '.source "R8$$SyntheticClass"\n\n'
        "# interfaces\n"
        ".implements Lio/reactivex/rxjava3/functions/Consumer;\n\n\n"
        "# instance fields\n"
        ".field public final synthetic f$0:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n\n"
        "# direct methods\n"
        ".method public synthetic constructor <init>(Lcom/newtube/mobile/ui/browse/ShortsFeedController;)V\n"
        "    .locals 0\n\n"
        "    invoke-direct {p0}, Ljava/lang/Object;-><init>()V\n\n"
        "    iput-object p1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController$$ExternalSyntheticLambda20;->f$0:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
        "    return-void\n"
        ".end method\n\n\n"
        "# virtual methods\n"
        ".method public final accept(Ljava/lang/Object;)V\n"
        "    .locals 2\n\n"
        "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController$$ExternalSyntheticLambda20;->f$0:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
        '    const-string v1, "format_error"\n\n'
        "    check-cast p1, Ljava/lang/Throwable;\n\n"
        "    invoke-virtual {v0, v1, p1}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->tubrRecoverActiveShort(Ljava/lang/String;Ljava/lang/Throwable;)V\n\n"
        "    return-void\n"
        ".end method\n"
    )
    with open(lambda20_path, "w", encoding="utf-8") as f:
        f.write(lambda20_src)
    print("  [hooked] ShortsFeedController$$ExternalSyntheticLambda20.smali :: routed format_error to tubrRecoverActiveShort")

    def tx_start_fresh_load_null_source(body):
        anchor = (
            "    :cond_1\n"
            "    iget-object v2, p2, Lcom/newtube/mobile/ui/browse/ShortsFeedController$ShortViewHolder;->buffering:Landroid/widget/ProgressBar;\n\n"
            "    const/16 v3, 0x8\n\n"
            "    invoke-virtual {v2, v3}, Landroid/view/View;->setVisibility(I)V\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique null-source anchor in ShortsFeedController.lambda$startFreshLoad$1")
        inject = (
            "    :cond_1\n"
            '    const-string v2, "null_source"\n\n'
            "    const/4 v3, 0x0\n\n"
            "    invoke-virtual {p0, v2, v3}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->tubrRecoverActiveShort(Ljava/lang/String;Ljava/lang/Throwable;)V\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(
        shorts_path,
        "private synthetic lambda$startFreshLoad$1(Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;Lcom/newtube/mobile/ui/browse/ShortsFeedController$ShortViewHolder;Ljava/util/AbstractMap$SimpleEntry;)V",
        tx_start_fresh_load_null_source,
    )

    shorts_listener_path = find_single(unpacked, "com/newtube/mobile/ui/browse/ShortsFeedController$1.smali")

    def tx_on_playback_state_changed(body):
        entry_anchor = "    .line 208\n"
        if body.count(entry_anchor) != 1:
            raise RuntimeError("Could not find unique entry anchor in ShortsFeedController$1.onPlaybackStateChanged")
        entry_inject = (
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController$1;->this$0:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            "    invoke-static {v0}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->-$$Nest$fgetmPlayingVideoId(Lcom/newtube/mobile/ui/browse/ShortsFeedController;)Ljava/lang/String;\n\n"
            "    move-result-object v0\n\n"
            "    invoke-static {v0, p1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logPlaybackState(Ljava/lang/String;I)V\n\n"
            "    .line 208\n"
        )
        body = body.replace(entry_anchor, entry_inject, 1)

        ready_anchor = (
            "    const/4 v0, 0x3\n\n"
            "    if-ne p1, v0, :cond_4\n\n"
            "    .line 214\n"
        )
        if body.count(ready_anchor) != 1:
            raise RuntimeError("Could not find unique STATE_READY anchor in ShortsFeedController$1.onPlaybackStateChanged")
        ready_inject = (
            "    const/4 v0, 0x3\n\n"
            "    if-ne p1, v0, :cond_4\n\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController$1;->this$0:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            "    invoke-static {v0}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->-$$Nest$fgetmPlayingVideoId(Lcom/newtube/mobile/ui/browse/ShortsFeedController;)Ljava/lang/String;\n\n"
            "    move-result-object v0\n\n"
            "    invoke-static {v0}, Lcom/newtube/mobile/ui/common/ShortsHelper;->clearShortRetry(Ljava/lang/String;)V\n\n"
            "    .line 214\n"
        )
        body = body.replace(ready_anchor, ready_inject, 1)

        ready_preload_anchor = (
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController$1;->this$0:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController$1;->this$0:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            "    invoke-static {v1}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->-$$Nest$fgetmCurrentPosition(Lcom/newtube/mobile/ui/browse/ShortsFeedController;)I\n\n"
            "    move-result v1\n\n"
            "    invoke-static {v0, v1}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->-$$Nest$mpreloadAdjacentShorts(Lcom/newtube/mobile/ui/browse/ShortsFeedController;I)V\n"
        )
        if body.count(ready_preload_anchor) != 1:
            raise RuntimeError("Could not find unique STATE_READY preload anchor in ShortsFeedController$1.onPlaybackStateChanged")
        ready_preload_inject = (
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController$1;->this$0:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            '    const-string v1, "ready"\n\n'
            "    invoke-virtual {v0, v1}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->tubrMaybePreloadNextShort(Ljava/lang/String;)V\n"
        )
        body = body.replace(ready_preload_anchor, ready_preload_inject, 1)

        ended_anchor = (
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController$1;->this$0:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            "    invoke-static {v0}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->-$$Nest$monShortPlaybackEnded(Lcom/newtube/mobile/ui/browse/ShortsFeedController;)V\n"
        )
        if body.count(ended_anchor) != 1:
            raise RuntimeError("Could not find unique STATE_ENDED anchor in ShortsFeedController$1.onPlaybackStateChanged")
        ended_inject = (
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController$1;->this$0:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            '    const-string v1, "ended"\n\n'
            "    invoke-virtual {v0, v1}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->tubrMaybePreloadNextShort(Ljava/lang/String;)V\n\n"
            + ended_anchor
        )
        return body.replace(ended_anchor, ended_inject, 1)

    replace_method_region(
        shorts_listener_path,
        "public onPlaybackStateChanged(I)V",
        tx_on_playback_state_changed,
    )

    with open(shorts_listener_path, "r", encoding="utf-8") as f:
        listener_text = f.read()
    extra_listener = ""
    if "onPlayerError(" not in listener_text:
        extra_listener += (
            "\n\n.method public onPlayerError(Landroidx/media3/common/PlaybackException;)V\n"
            "    .locals 2\n"
            '    .param p1, "error"    # Landroidx/media3/common/PlaybackException;\n\n'
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController$1;->this$0:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            '    const-string v1, "player_error"\n\n'
            "    invoke-virtual {v0, v1, p1}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->tubrRecoverActiveShort(Ljava/lang/String;Ljava/lang/Throwable;)V\n\n"
            "    return-void\n"
            ".end method\n"
        )
    if "onIsLoadingChanged(" not in listener_text:
        extra_listener += (
            "\n\n.method public onIsLoadingChanged(Z)V\n"
            "    .locals 2\n"
            '    .param p1, "isLoading"    # Z\n\n'
            "    if-nez p1, :cond_ab_still_loading\n\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController$1;->this$0:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            '    const-string v1, "loaded"\n\n'
            "    invoke-virtual {v0, v1}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->tubrMaybePreloadNextShort(Ljava/lang/String;)V\n\n"
            "    :cond_ab_still_loading\n"
            "    return-void\n"
            ".end method\n"
        )
    if extra_listener:
        with open(shorts_listener_path, "w", encoding="utf-8") as f:
            f.write(listener_text + extra_listener)
        print("  [hooked] ShortsFeedController$1.smali :: added onPlayerError & onIsLoadingChanged")

    def tx_load_initial_shorts_err(body):
        anchor = (
            "    if-eqz v0, :cond_0\n\n"
            "    .line 1165\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mActivity:Landroidx/fragment/app/FragmentActivity;\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique empty-videos anchor in ShortsFeedController.lambda$loadInitialShorts$1")
        inject = (
            "    if-eqz v0, :cond_0\n\n"
            '    const-string v0, "feed_error"\n\n'
            "    const/4 v1, 0x0\n\n"
            "    invoke-static {v0, v1, p1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->logError(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Throwable;)V\n\n"
            "    iget-boolean v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mActive:Z\n\n"
            "    if-eqz v0, :cond_ab_no_feed_retry\n\n"
            "    invoke-static {}, Lcom/newtube/mobile/ui/common/ShortsHelper;->shouldRetryShortsFeed()Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_ab_no_feed_retry\n\n"
            "    invoke-direct {p0}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->loadInitialShorts()V\n\n"
            "    return-void\n\n"
            "    :cond_ab_no_feed_retry\n"
            "    .line 1165\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mActivity:Landroidx/fragment/app/FragmentActivity;\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(
        shorts_path,
        "private synthetic lambda$loadInitialShorts$1(Ljava/lang/Throwable;)V",
        tx_load_initial_shorts_err,
    )


def hook_shorts_detection(unpacked):
    filter_path = find_single(unpacked, "com/newtube/mobile/ui/common/ShortsFilter.smali")

    def tx_is_short(body):
        if "    .locals 1\n" not in body:
            raise RuntimeError("Could not find .locals 1 in ShortsFilter.isShort")
        anchor = (
            "    if-eqz p0, :cond_1\n\n"
            "    iget-boolean v0, p0, Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;->isShorts:Z\n\n"
            "    if-nez v0, :cond_0\n\n"
            "    invoke-static {p0}, Lcom/newtube/mobile/ui/common/ShortsFilter;->isShortsTile(Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;)Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_1\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique isShort anchor in ShortsFilter.isShort")
        body = body.replace("    .locals 1\n", "    .locals 4\n", 1)
        inject = (
            "    if-eqz p0, :cond_1\n\n"
            "    iget-boolean v0, p0, Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;->isShorts:Z\n\n"
            "    if-nez v0, :cond_0\n\n"
            "    iget-object v1, p0, Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;->badge:Ljava/lang/String;\n\n"
            "    iget-object v2, p0, Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;->cardImageUrl:Ljava/lang/String;\n\n"
            "    iget-object v3, p0, Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;->altCardImageUrl:Ljava/lang/String;\n\n"
            "    invoke-static {v0, v1, v2, v3}, Lcom/newtube/mobile/ui/common/ShortsHelper;->isShortVideo(ZLjava/lang/String;Ljava/lang/String;Ljava/lang/String;)Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_ab_check_tile\n\n"
            "    const/4 v0, 0x1\n\n"
            "    iput-boolean v0, p0, Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;->isShorts:Z\n\n"
            "    return v0\n\n"
            "    :cond_ab_check_tile\n"
            "    invoke-static {p0}, Lcom/newtube/mobile/ui/common/ShortsFilter;->isShortsTile(Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;)Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_1\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(filter_path, "public static isShort(Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;)Z", tx_is_short)

    helper_path = find_single(unpacked, "com/liskovsoft/youtubeapi/common/models/gen/CommonHelperKt.smali")

    def tx_video_item(body):
        anchor = "    return v0\n"
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique return in CommonHelperKt.isShorts(VideoItem)")
        inject = (
            "    if-nez v0, :cond_ab_vi_true\n\n"
            "    invoke-static {p0}, Lcom/liskovsoft/youtubeapi/common/models/gen/CommonHelperKt;->getBadgeStyle(Lcom/liskovsoft/youtubeapi/common/models/gen/VideoItem;)Ljava/lang/String;\n\n"
            "    move-result-object v1\n\n"
            "    invoke-static {v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->isShortsBadge(Ljava/lang/String;)Z\n\n"
            "    move-result v1\n\n"
            "    if-nez v1, :cond_ab_vi_true\n\n"
            "    invoke-static {p0}, Lcom/liskovsoft/youtubeapi/common/models/gen/CommonHelperKt;->getBadgeText(Lcom/liskovsoft/youtubeapi/common/models/gen/VideoItem;)Ljava/lang/String;\n\n"
            "    move-result-object v1\n\n"
            "    invoke-static {v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->isShortsBadge(Ljava/lang/String;)Z\n\n"
            "    move-result v1\n\n"
            "    if-nez v1, :cond_ab_vi_true\n\n"
            "    invoke-virtual {p0}, Lcom/liskovsoft/youtubeapi/common/models/gen/VideoItem;->getNavigationEndpoint()Lcom/liskovsoft/youtubeapi/common/models/gen/NavigationEndpointItem;\n\n"
            "    move-result-object v1\n\n"
            "    if-eqz v1, :cond_ab_vi_false\n\n"
            "    invoke-virtual {v1}, Lcom/liskovsoft/youtubeapi/common/models/gen/NavigationEndpointItem;->getReelWatchEndpoint()Lcom/liskovsoft/youtubeapi/browse/v2/gen/ReelWatchEndpoint;\n\n"
            "    move-result-object v1\n\n"
            "    if-eqz v1, :cond_ab_vi_false\n\n"
            "    :cond_ab_vi_true\n"
            "    const/4 v0, 0x1\n\n"
            "    return v0\n\n"
            "    :cond_ab_vi_false\n"
            "    const/4 v0, 0x0\n\n"
            "    return v0\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(helper_path, "public static final isShorts(Lcom/liskovsoft/youtubeapi/common/models/gen/VideoItem;)Z", tx_video_item)

    def tx_tile_item(body):
        anchor = "    :goto_0\n    return v0\n"
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique return in CommonHelperKt.isShorts(TileItem)")
        inject = (
            "    :goto_0\n"
            "    if-nez v0, :cond_ab_ti_true\n\n"
            "    invoke-static {p0}, Lcom/liskovsoft/youtubeapi/common/models/gen/CommonHelperKt;->getBadgeStyle(Lcom/liskovsoft/youtubeapi/common/models/gen/TileItem;)Ljava/lang/String;\n\n"
            "    move-result-object v1\n\n"
            "    invoke-static {v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->isShortsBadge(Ljava/lang/String;)Z\n\n"
            "    move-result v1\n\n"
            "    if-nez v1, :cond_ab_ti_true\n\n"
            "    invoke-static {p0}, Lcom/liskovsoft/youtubeapi/common/models/gen/CommonHelperKt;->getBadgeText(Lcom/liskovsoft/youtubeapi/common/models/gen/TileItem;)Ljava/lang/String;\n\n"
            "    move-result-object v1\n\n"
            "    invoke-static {v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->isShortsBadge(Ljava/lang/String;)Z\n\n"
            "    move-result v1\n\n"
            "    if-nez v1, :cond_ab_ti_true\n\n"
            "    invoke-virtual {p0}, Lcom/liskovsoft/youtubeapi/common/models/gen/TileItem;->getContentType()Ljava/lang/String;\n\n"
            "    move-result-object v1\n\n"
            "    invoke-static {v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->isShortsBadge(Ljava/lang/String;)Z\n\n"
            "    move-result v1\n\n"
            "    if-nez v1, :cond_ab_ti_true\n\n"
            "    invoke-virtual {p0}, Lcom/liskovsoft/youtubeapi/common/models/gen/TileItem;->getOnSelectCommand()Lcom/liskovsoft/youtubeapi/common/models/gen/NavigationEndpointItem;\n\n"
            "    move-result-object v1\n\n"
            "    if-eqz v1, :cond_ab_ti_false\n\n"
            "    invoke-virtual {v1}, Lcom/liskovsoft/youtubeapi/common/models/gen/NavigationEndpointItem;->getReelWatchEndpoint()Lcom/liskovsoft/youtubeapi/browse/v2/gen/ReelWatchEndpoint;\n\n"
            "    move-result-object v1\n\n"
            "    if-eqz v1, :cond_ab_ti_false\n\n"
            "    :cond_ab_ti_true\n"
            "    const/4 v0, 0x1\n\n"
            "    return v0\n\n"
            "    :cond_ab_ti_false\n"
            "    const/4 v0, 0x0\n\n"
            "    return v0\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(helper_path, "public static final isShorts(Lcom/liskovsoft/youtubeapi/common/models/gen/TileItem;)Z", tx_tile_item)

    v2_tile_path = find_single(unpacked, "com/liskovsoft/youtubeapi/common/models/V2/TileItem.smali")

    def tx_v2_tile(body):
        if "    .locals 2\n" not in body:
            raise RuntimeError("Could not find .locals 2 in V2/TileItem.isShorts")
        anchor = "    :goto_0\n    return v0\n"
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique return in V2/TileItem.isShorts")
        body = body.replace("    .locals 2\n", "    .locals 4\n", 1)
        inject = (
            "    :goto_0\n"
            "    if-nez v0, :cond_ab_v2_true\n\n"
            "    invoke-direct {p0}, Lcom/liskovsoft/youtubeapi/common/models/V2/TileItem;->getBadgeStyles()[Ljava/lang/String;\n\n"
            "    move-result-object v1\n\n"
            "    if-eqz v1, :cond_ab_v2_false\n\n"
            "    array-length v2, v1\n\n"
            "    const/4 v3, 0x0\n\n"
            "    :goto_ab_v2_loop\n"
            "    if-ge v3, v2, :cond_ab_v2_false\n\n"
            "    aget-object v0, v1, v3\n\n"
            "    invoke-static {v0}, Lcom/newtube/mobile/ui/common/ShortsHelper;->isShortsBadge(Ljava/lang/String;)Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_ab_v2_next\n\n"
            "    :cond_ab_v2_true\n"
            "    const/4 v0, 0x1\n\n"
            "    return v0\n\n"
            "    :cond_ab_v2_next\n"
            "    add-int/lit8 v3, v3, 0x1\n\n"
            "    goto :goto_ab_v2_loop\n\n"
            "    :cond_ab_v2_false\n"
            "    const/4 v0, 0x0\n\n"
            "    return v0\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(v2_tile_path, "public isShorts()Z", tx_v2_tile)


def hook_glide_module(unpacked):
    path = find_single(unpacked, "com/newtube/mobile/NewTubeGlideModule.smali")
    with open(path, "r", encoding="utf-8") as f:
        text = f.read()
    if "registerComponents(" in text:
        raise RuntimeError("NewTubeGlideModule.smali already defines registerComponents()")
    method = (
        "\n.method public registerComponents(Landroid/content/Context;Lcom/bumptech/glide/Glide;Lcom/bumptech/glide/Registry;)V\n"
        "    .locals 0\n"
        '    .param p1, "context"    # Landroid/content/Context;\n'
        '    .param p2, "glide"    # Lcom/bumptech/glide/Glide;\n'
        '    .param p3, "registry"    # Lcom/bumptech/glide/Registry;\n'
        "\n"
        "    invoke-static {p3}, Lcom/newtube/mobile/GlideOkHttpUrlLoader;->register(Lcom/bumptech/glide/Registry;)V\n"
        "\n"
        "    return-void\n"
        ".end method\n"
    )
    with open(path, "w", encoding="utf-8") as f:
        f.write(text + method)
    print("  [hooked] NewTubeGlideModule.smali :: registerComponents")


def hook_shorts_offscreen_pause(unpacked):
    # 1. Settings toggle in Playback settings page (default OFF)
    player_pages_path = find_single(unpacked, "com/newtube/mobile/ui/settings/PlayerPages.smali")

    def tx_player_pages_playback(body):
        anchor = "    new-instance v6, Lcom/newtube/mobile/ui/settings/SettingsPages$Page;\n"
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique SettingsPages$Page anchor in PlayerPages.playback")
        inject = (
            "    invoke-static {p0, v0}, Lcom/newtube/mobile/ui/settings/AntiBlockSettingsHelper;->appendShortsPlaybackRow(Landroid/content/Context;Ljava/util/List;)V\n\n"
            + anchor
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(
        player_pages_path,
        "public static playback(Landroid/content/Context;)Lcom/newtube/mobile/ui/settings/SettingsPages$Page;",
        tx_player_pages_playback,
    )

    # 2. MobileBrowseActivity: host visibility, screen-off receiver registration, and off-screen pause
    browse_act_path = find_single(unpacked, "com/newtube/mobile/ui/browse/MobileBrowseActivity.smali")

    def tx_browse_on_pause(body):
        anchor = (
            "    .line 3250\n"
            "    :cond_0\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/MobileBrowseActivity;->mShortsController:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            "    if-eqz v0, :cond_1\n\n"
            "    .line 3251\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/MobileBrowseActivity;->mShortsController:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            "    invoke-virtual {v0}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->pause()V\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique mShortsController.pause anchor in MobileBrowseActivity.onPause")
        inject = (
            "    .line 3250\n"
            "    :cond_0\n"
            "    const/4 v0, 0x0\n\n"
            "    invoke-static {v0}, Lcom/newtube/mobile/ui/common/ShortsHelper;->setShortsHostVisible(Z)V\n\n"
            "    invoke-static {p0}, Lcom/newtube/mobile/ui/common/ShortsHelper;->shouldPauseShortWhenOffScreen(Landroid/content/Context;)Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_1\n\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/MobileBrowseActivity;->mShortsController:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            "    if-eqz v0, :cond_1\n\n"
            "    .line 3251\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/MobileBrowseActivity;->mShortsController:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            "    invoke-virtual {v0}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->pause()V\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(browse_act_path, "public onPause()V", tx_browse_on_pause)

    def tx_browse_on_stop(body):
        anchor = "    invoke-super {p0}, Landroidx/fragment/app/FragmentActivity;->onStop()V\n"
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique super.onStop anchor in MobileBrowseActivity.onStop")
        inject = (
            anchor + "\n"
            "    const/4 v0, 0x0\n\n"
            "    invoke-static {v0}, Lcom/newtube/mobile/ui/common/ShortsHelper;->setShortsHostVisible(Z)V\n\n"
            "    invoke-static {p0}, Lcom/newtube/mobile/ui/common/ShortsHelper;->shouldPauseShortWhenOffScreen(Landroid/content/Context;)Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_ab_stop_skip\n\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/MobileBrowseActivity;->mShortsController:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            "    if-eqz v0, :cond_ab_stop_skip\n\n"
            "    invoke-virtual {v0}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->pause()V\n\n"
            "    :cond_ab_stop_skip\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(browse_act_path, "public onStop()V", tx_browse_on_stop)

    def tx_browse_on_resume(body):
        anchor = (
            "    .line 3045\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/MobileBrowseActivity;->mShortsController:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique mShortsController.resume anchor in MobileBrowseActivity.onResume")
        inject = (
            "    const/4 v1, 0x1\n\n"
            "    invoke-static {v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->setShortsHostVisible(Z)V\n\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/MobileBrowseActivity;->mShortsController:Lcom/newtube/mobile/ui/browse/ShortsFeedController;\n\n"
            "    if-eqz v1, :cond_ab_res_skip_reg\n\n"
            "    invoke-static {p0, v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->registerShortsController(Landroid/content/Context;Ljava/lang/Object;)V\n\n"
            "    :cond_ab_res_skip_reg\n"
            + anchor
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(browse_act_path, "public onResume()V", tx_browse_on_resume)

    # 3. ShortsFeedController: guard all async/resume play-when-ready transitions
    shorts_path = find_single(unpacked, "com/newtube/mobile/ui/browse/ShortsFeedController.smali")
    with open(shorts_path, "r", encoding="utf-8") as f:
        sfc_txt = f.read()
    if ".method public tubrPlayWhenReadyIfAllowed(" not in sfc_txt:
        pwr_method = (
            "\n\n.method public tubrPlayWhenReadyIfAllowed()V\n"
            "    .locals 2\n\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mPlayer:Landroidx/media3/exoplayer/ExoPlayer;\n\n"
            "    if-nez v0, :cond_ab_pwr_chk\n\n"
            "    return-void\n\n"
            "    :cond_ab_pwr_chk\n"
            "    iget-object v1, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mActivity:Landroidx/fragment/app/FragmentActivity;\n\n"
            "    invoke-static {v1}, Lcom/newtube/mobile/ui/common/ShortsHelper;->shouldPlayShortNow(Landroid/content/Context;)Z\n\n"
            "    move-result v1\n\n"
            "    invoke-interface {v0, v1}, Landroidx/media3/common/Player;->setPlayWhenReady(Z)V\n\n"
            "    return-void\n"
            ".end method\n"
        )
        with open(shorts_path, "w", encoding="utf-8") as f:
            f.write(sfc_txt + pwr_method)
        print("  [hooked] ShortsFeedController.smali :: added tubrPlayWhenReadyIfAllowed")

    def tx_sfc_resume(body):
        anchor = (
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mPlayingVideoId:Ljava/lang/String;\n\n"
            "    if-eqz v0, :cond_0\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique resume anchor in ShortsFeedController.resume")
        inject = (
            anchor + "\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mActivity:Landroidx/fragment/app/FragmentActivity;\n\n"
            "    invoke-static {v0}, Lcom/newtube/mobile/ui/common/ShortsHelper;->shouldPlayShortNow(Landroid/content/Context;)Z\n\n"
            "    move-result v0\n\n"
            "    if-nez v0, :cond_ab_res_ok\n\n"
            "    return-void\n\n"
            "    :cond_ab_res_ok\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(shorts_path, "public resume()V", tx_sfc_resume)

    def tx_sfc_replay(body):
        anchor = (
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mPlayer:Landroidx/media3/exoplayer/ExoPlayer;\n\n"
            "    const/4 v1, 0x1\n\n"
            "    invoke-interface {v0, v1}, Landroidx/media3/common/Player;->setPlayWhenReady(Z)V\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique setPlayWhenReady anchor in ShortsFeedController.replayCurrentShort")
        inject = "    invoke-virtual {p0}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->tubrPlayWhenReadyIfAllowed()V\n"
        return body.replace(anchor, inject, 1)

    replace_method_region(shorts_path, "private replayCurrentShort()V", tx_sfc_replay)

    def tx_sfc_start_fresh_pwr(body):
        local_anchor = (
            "    iget-object v3, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mPlayer:Landroidx/media3/exoplayer/ExoPlayer;\n\n"
            "    invoke-interface {v3, v2}, Landroidx/media3/common/Player;->setPlayWhenReady(Z)V\n"
        )
        cached_anchor = (
            "    iget-object v4, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mPlayer:Landroidx/media3/exoplayer/ExoPlayer;\n\n"
            "    invoke-interface {v4, v2}, Landroidx/media3/common/Player;->setPlayWhenReady(Z)V\n"
        )
        if body.count(local_anchor) != 1 or body.count(cached_anchor) != 1:
            raise RuntimeError("Could not find unique setPlayWhenReady anchors in ShortsFeedController.startFreshLoad")
        inject = "    invoke-virtual {p0}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->tubrPlayWhenReadyIfAllowed()V\n"
        body = body.replace(local_anchor, inject, 1)
        return body.replace(cached_anchor, inject, 1)

    replace_method_region(
        shorts_path,
        "private startFreshLoad(Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;Lcom/newtube/mobile/ui/browse/ShortsFeedController$ShortViewHolder;)V",
        tx_sfc_start_fresh_pwr,
    )

    def tx_sfc_lambda1_pwr(body):
        anchor = (
            "    iget-object v2, p0, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->mPlayer:Landroidx/media3/exoplayer/ExoPlayer;\n\n"
            "    const/4 v3, 0x1\n\n"
            "    invoke-interface {v2, v3}, Landroidx/media3/common/Player;->setPlayWhenReady(Z)V\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique setPlayWhenReady anchor in ShortsFeedController.lambda$startFreshLoad$1")
        inject = "    invoke-virtual {p0}, Lcom/newtube/mobile/ui/browse/ShortsFeedController;->tubrPlayWhenReadyIfAllowed()V\n"
        return body.replace(anchor, inject, 1)

    replace_method_region(
        shorts_path,
        "private synthetic lambda$startFreshLoad$1(Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;Lcom/newtube/mobile/ui/browse/ShortsFeedController$ShortViewHolder;Ljava/util/AbstractMap$SimpleEntry;)V",
        tx_sfc_lambda1_pwr,
    )

    # 4. MobilePlaybackActivity: pause Shorts on off-screen/screen-off, skip PiP & background audio for Shorts
    mpa_path = find_single(unpacked, "com/newtube/mobile/ui/playback/MobilePlaybackActivity.smali")
    with open(mpa_path, "r", encoding="utf-8") as f:
        mpa_txt = f.read()
    mpa_extra = ""
    if ".method public tubrIsShortBlockingBackground(" not in mpa_txt:
        mpa_extra += (
            "\n\n.method public tubrIsShortBlockingBackground()Z\n"
            "    .locals 2\n\n"
            "    invoke-static {p0}, Lcom/newtube/mobile/ui/common/ShortsHelper;->shouldPauseShortWhenOffScreen(Landroid/content/Context;)Z\n\n"
            "    move-result v0\n\n"
            "    const/4 v1, 0x0\n\n"
            "    if-nez v0, :cond_ab_blk_chk\n\n"
            "    return v1\n\n"
            "    :cond_ab_blk_chk\n"
            "    invoke-virtual {p0}, Lcom/newtube/mobile/ui/playback/MobilePlaybackActivity;->getVideo()Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;\n\n"
            "    move-result-object v0\n\n"
            "    if-nez v0, :cond_ab_blk_vid\n\n"
            "    return v1\n\n"
            "    :cond_ab_blk_vid\n"
            "    invoke-static {v0}, Lcom/newtube/mobile/ui/common/ShortsFilter;->isShort(Lcom/liskovsoft/smartyoutubetv2/common/app/models/data/Video;)Z\n\n"
            "    move-result v0\n\n"
            "    return v0\n"
            ".end method\n"
        )
    if ".method public tubrPauseIfShortOffScreen(" not in mpa_txt:
        mpa_extra += (
            "\n\n.method public tubrPauseIfShortOffScreen()V\n"
            "    .locals 2\n\n"
            "    invoke-virtual {p0}, Lcom/newtube/mobile/ui/playback/MobilePlaybackActivity;->tubrIsShortBlockingBackground()Z\n\n"
            "    move-result v0\n\n"
            "    if-nez v0, :cond_ab_pause_short\n\n"
            "    return-void\n\n"
            "    :cond_ab_pause_short\n"
            "    const/4 v1, 0x0\n\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/playback/MobilePlaybackActivity;->mExoPlayerController:Lcom/newtube/mobile/player/Media3PlayerController;\n\n"
            "    if-eqz v0, :cond_ab_pause_p\n\n"
            "    invoke-virtual {v0, v1}, Lcom/newtube/mobile/player/Media3PlayerController;->setPlayWhenReady(Z)V\n\n"
            "    :cond_ab_pause_p\n"
            "    iget-object v0, p0, Lcom/newtube/mobile/ui/playback/MobilePlaybackActivity;->mPlayer:Landroidx/media3/exoplayer/ExoPlayer;\n\n"
            "    if-eqz v0, :cond_ab_pause_done\n\n"
            "    invoke-interface {v0, v1}, Landroidx/media3/common/Player;->setPlayWhenReady(Z)V\n\n"
            "    :cond_ab_pause_done\n"
            "    return-void\n"
            ".end method\n"
        )
    if mpa_extra:
        with open(mpa_path, "w", encoding="utf-8") as f:
            f.write(mpa_txt + mpa_extra)
        print("  [hooked] MobilePlaybackActivity.smali :: added tubrIsShortBlockingBackground & tubrPauseIfShortOffScreen")

    def tx_mpa_on_resume(body):
        anchor = "    invoke-super {p0}, Lcom/newtube/mobile/ui/common/MobileActivity;->onResume()V\n"
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique super.onResume anchor in MobilePlaybackActivity.onResume")
        inject = (
            anchor + "\n"
            "    invoke-static {p0, p0}, Lcom/newtube/mobile/ui/common/ShortsHelper;->registerPlaybackActivity(Landroid/content/Context;Ljava/lang/Object;)V\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(mpa_path, "public onResume()V", tx_mpa_on_resume)

    def tx_mpa_on_pause(body):
        anchor = "    .line 2066\n"
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique entry anchor in MobilePlaybackActivity.onPause")
        inject = (
            "    invoke-virtual {p0}, Lcom/newtube/mobile/ui/playback/MobilePlaybackActivity;->tubrPauseIfShortOffScreen()V\n\n"
            + anchor
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(mpa_path, "public onPause()V", tx_mpa_on_pause)

    def tx_mpa_on_user_leave(body):
        anchor = "    invoke-super {p0}, Landroidx/activity/ComponentActivity;->onUserLeaveHint()V\n"
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique super.onUserLeaveHint anchor in MobilePlaybackActivity.onUserLeaveHint")
        inject = (
            anchor + "\n"
            "    invoke-virtual {p0}, Lcom/newtube/mobile/ui/playback/MobilePlaybackActivity;->tubrIsShortBlockingBackground()Z\n\n"
            "    move-result v0\n\n"
            "    if-eqz v0, :cond_ab_leave_ok\n\n"
            "    invoke-virtual {p0}, Lcom/newtube/mobile/ui/playback/MobilePlaybackActivity;->tubrPauseIfShortOffScreen()V\n\n"
            "    return-void\n\n"
            "    :cond_ab_leave_ok\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(mpa_path, "public onUserLeaveHint()V", tx_mpa_on_user_leave)

    def tx_mpa_on_stop(body):
        anchor = (
            "    .line 2112\n"
            "    invoke-direct {p0, v0}, Lcom/newtube/mobile/ui/playback/MobilePlaybackActivity;->setBackgroundAudioMode(Z)V\n"
        )
        if body.count(anchor) != 1:
            raise RuntimeError("Could not find unique setBackgroundAudioMode anchor in MobilePlaybackActivity.onStop")
        inject = (
            "    invoke-virtual {p0}, Lcom/newtube/mobile/ui/playback/MobilePlaybackActivity;->tubrIsShortBlockingBackground()Z\n\n"
            "    move-result v2\n\n"
            "    if-eqz v2, :cond_ab_stop_allow_bg\n\n"
            "    invoke-virtual {p0}, Lcom/newtube/mobile/ui/playback/MobilePlaybackActivity;->tubrPauseIfShortOffScreen()V\n\n"
            "    goto :cond_2\n\n"
            "    :cond_ab_stop_allow_bg\n"
            + anchor
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(mpa_path, "public onStop()V", tx_mpa_on_stop)


def hook_launch_overlay(unpacked):
    path = find_single(unpacked, "com/newtube/mobile/ui/common/LiquidGlassLaunchOverlay.smali")

    def tx_hero(_body):
        return (
            "    .locals 13\n"
            "\n"
            "    move-object/from16 v0, p1\n"
            "    move/from16 v1, p2\n"
            "    move/from16 v2, p3\n"
            "    move/from16 v3, p4\n"
            "    move/from16 v4, p5\n"
            "    move/from16 v5, p6\n"
            "    move-object/from16 v11, p0\n"
            "\n"
            "    iget-object v9, v11, Lcom/newtube/mobile/ui/common/LiquidGlassLaunchOverlay;->accentPalette:Lcom/newtube/mobile/ui/common/AccentTheme$Palette;\n"
            "    iget v6, v9, Lcom/newtube/mobile/ui/common/AccentTheme$Palette;->id:I\n"
            "    iget v7, v9, Lcom/newtube/mobile/ui/common/AccentTheme$Palette;->accentPrimary:I\n"
            "    iget-boolean v8, v11, Lcom/newtube/mobile/ui/common/LiquidGlassLaunchOverlay;->isLightTheme:Z\n"
            "    iget-object v9, v11, Lcom/newtube/mobile/ui/common/LiquidGlassLaunchOverlay;->heroBadgeShader:Landroid/graphics/LinearGradient;\n"
            "    iget-object v10, v11, Lcom/newtube/mobile/ui/common/LiquidGlassLaunchOverlay;->shaderMatrix:Landroid/graphics/Matrix;\n"
            "    iget-object v12, v11, Lcom/newtube/mobile/ui/common/LiquidGlassLaunchOverlay;->pillPath:Landroid/graphics/Path;\n"
            "    iget-object v11, v11, Lcom/newtube/mobile/ui/common/LiquidGlassLaunchOverlay;->pillFillPaint:Landroid/graphics/Paint;\n"
            "\n"
            "    invoke-static/range {v0 .. v12}, Lcom/newtube/mobile/ui/common/TubrLaunchLogoHelper;->drawHeroT(Landroid/graphics/Canvas;FFFFFIIZLandroid/graphics/Shader;Landroid/graphics/Matrix;Landroid/graphics/Paint;Landroid/graphics/Path;)V\n"
            "\n"
            "    return-void\n"
        )

    def tx_wave(_body):
        return (
            "    .locals 16\n"
            "\n"
            "    move-object/from16 v0, p1\n"
            "    move/from16 v1, p2\n"
            "    move/from16 v2, p3\n"
            "    move/from16 v3, p4\n"
            "    move/from16 v4, p5\n"
            "    move/from16 v5, p6\n"
            "    move/from16 v6, p7\n"
            "    move/from16 v7, p8\n"
            "    move/from16 v8, p9\n"
            "    move-object/from16 v14, p0\n"
            "\n"
            "    iget v9, v14, Lcom/newtube/mobile/ui/common/LiquidGlassLaunchOverlay;->density:F\n"
            "    invoke-static {}, Lcom/newtube/mobile/ui/common/DevicePerformanceTier;->getLaunchRayScale()F\n"
            "    move-result v10\n"
            "    iget-boolean v11, v14, Lcom/newtube/mobile/ui/common/LiquidGlassLaunchOverlay;->isLightTheme:Z\n"
            "    iget-object v15, v14, Lcom/newtube/mobile/ui/common/LiquidGlassLaunchOverlay;->accentPalette:Lcom/newtube/mobile/ui/common/AccentTheme$Palette;\n"
            "    iget v12, v15, Lcom/newtube/mobile/ui/common/AccentTheme$Palette;->id:I\n"
            "    iget v13, v15, Lcom/newtube/mobile/ui/common/AccentTheme$Palette;->accentPrimary:I\n"
            "    iget-object v15, v14, Lcom/newtube/mobile/ui/common/LiquidGlassLaunchOverlay;->miniTriPath:Landroid/graphics/Path;\n"
            "    iget-object v14, v14, Lcom/newtube/mobile/ui/common/LiquidGlassLaunchOverlay;->miniPillPaint:Landroid/graphics/Paint;\n"
            "\n"
            "    invoke-static/range {v0 .. v15}, Lcom/newtube/mobile/ui/common/TubrLaunchLogoHelper;->drawTinyTWave(Landroid/graphics/Canvas;IIFFFFFFFFZIILandroid/graphics/Paint;Landroid/graphics/Path;)I\n"
            "    move-result v0\n"
            "    move-object/from16 v1, p0\n"
            "    iput v0, v1, Lcom/newtube/mobile/ui/common/LiquidGlassLaunchOverlay;->lastVisibleMiniLogoCount:I\n"
            "\n"
            "    return-void\n"
        )

    replace_method_region(path, "private drawHeroEmblem(Landroid/graphics/Canvas;FFFFFF)V", tx_hero)
    replace_method_region(path, "private drawTinyLogoWave(Landroid/graphics/Canvas;IIFFFFFF)V", tx_wave)


def rebrand_smali_ui_strings(unpacked, app_name):
    replacements = [
        (
            "com/newtube/mobile/ui/common/AccentTheme.smali",
            'const-string v3, "NewTUBE"',
            f'const-string v3, "{app_name}"',
            1,
        ),
        (
            "com/newtube/mobile/ui/browse/MessagesInboxSheet.smali",
            'const-string v12, "Now you can share videos and invite friends right from NewTube"',
            f'const-string v12, "Now you can share videos and invite friends right from {app_name}"',
            1,
        ),
        (
            "com/newtube/mobile/ui/common/YouTubeLookPrefs.smali",
            'const-string v0, "Profile: YouTube 2026.12 \\u00b7 Checks weekly via NewTube releases"',
            f'const-string v0, "Profile: YouTube 2026.12 \\u00b7 Checks weekly via {app_name} releases"',
            1,
        ),
        (
            "com/newtube/mobile/ui/settings/AppPages.smali",
            'const-string v1, "Checking for YouTube UI & NewTube updates\\u2026"',
            f'const-string v1, "Checking for YouTube UI & {app_name} updates\\u2026"',
            1,
        ),
        (
            "com/newtube/mobile/downloads/DownloadMenu.smali",
            'const-string v3, "Download/NewTube/"',
            f'const-string v3, "Download/{app_name}/"',
            1,
        ),
        (
            "com/newtube/mobile/downloads/DownloadMenu.smali",
            'const-string v3, "Music/NewTube/"',
            f'const-string v3, "Music/{app_name}/"',
            1,
        ),
        (
            "com/newtube/mobile/downloads/DownloadMenu.smali",
            'const-string v3, "Movies/NewTube/"',
            f'const-string v3, "Movies/{app_name}/"',
            1,
        ),
        (
            "com/newtube/mobile/downloads/DownloadStorage.smali",
            '.field private static final FOLDER:Ljava/lang/String; = "NewTube"',
            f'.field private static final FOLDER:Ljava/lang/String; = "{app_name}"',
            1,
        ),
        (
            "com/newtube/mobile/downloads/DownloadStorage.smali",
            '"NewTube"',
            f'"{app_name}"',
            5,
        ),
        (
            "com/liskovsoft/appupdatechecker2/AppUpdateChecker.smali",
            'const-string v3, "The downloaded file is not NewTube "',
            f'const-string v3, "The downloaded file is not {app_name} "',
            1,
        ),
        (
            "com/liskovsoft/smartyoutubetv2/common/misc/DiagnosticLog.smali",
            'const-string v7, "newtube-diagnostics-"',
            f'const-string v7, "{app_name.lower()}-diagnostics-"',
            1,
        ),
    ]
    # Note: DownloadStorage.smali already had its .field line replaced above, so handle DownloadStorage count carefully.
    seen_counts = []
    for rel_path, old, new, expected in replacements:
        path = find_single(unpacked, rel_path)
        with open(path, "r", encoding="utf-8") as f:
            txt = f.read()
        if rel_path.endswith("DownloadStorage.smali") and old == '"NewTube"':
            expected = 4
        actual = txt.count(old)
        if actual != expected:
            raise RuntimeError(
                f"Expected {expected} occurrences of {old!r} in {rel_path}, found {actual}"
            )
        updated = txt.replace(old, new)
        with open(path, "w", encoding="utf-8") as f:
            f.write(updated)
        seen_counts.append((rel_path, actual))
    print(f"  [rebrand] Replaced hardcoded NewTube UI strings in {len(seen_counts)} smali targets")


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


def patch_manifest_keepalive_service(unpacked):
    manifest_path = os.path.join(unpacked, "AndroidManifest.xml")
    with open(manifest_path, "r", encoding="utf-8") as f:
        manifest = f.read()

    perm_line = '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE"/>'
    if "android.permission.FOREGROUND_SERVICE_SPECIAL_USE" not in manifest:
        anchor = '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC"/>'
        assert anchor in manifest, "Could not find FOREGROUND_SERVICE_DATA_SYNC permission anchor in AndroidManifest.xml"
        manifest = manifest.replace(anchor, anchor + "\n" + perm_line, 1)

    service_block = (
        '        <service android:exported="false" android:foregroundServiceType="specialUse" '
        'android:name="com.newtube.mobile.ui.common.AntiBlockKeepaliveService" android:stopWithTask="false">\n'
        '            <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" '
        'android:value="Local loopback DPI bypass proxy and network-change strategy monitor"/>\n'
        '        </service>\n'
    )
    if "com.newtube.mobile.ui.common.AntiBlockKeepaliveService" not in manifest:
        app_close = "    </application>"
        assert app_close in manifest, "Could not find </application> anchor in AndroidManifest.xml"
        manifest = manifest.replace(app_close, service_block + app_close, 1)

    assert "android.permission.FOREGROUND_SERVICE_SPECIAL_USE" in manifest
    assert "com.newtube.mobile.ui.common.AntiBlockKeepaliveService" in manifest
    assert "PROPERTY_SPECIAL_USE_FGS_SUBTYPE" in manifest
    with open(manifest_path, "w", encoding="utf-8") as f:
        f.write(manifest)
    print("  [manifest] Added FOREGROUND_SERVICE_SPECIAL_USE + AntiBlockKeepaliveService (stopWithTask=false)")


def rebrand_for_tubr(unpacked, new_pkg, app_name, update_repo, update_json, branding_dir):
    import xml.etree.ElementTree as ET

    old_pkg = "io.github.aleixrodriala.arc.debug"
    tubr_repo_url = f"https://github.com/{update_repo}"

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

    # 2. All res/values*/strings.xml: update About URLs in default strings.xml and replace every visible NewTube -> Tubr.
    url_overrides = {
        "about_source_code_url": tubr_repo_url,
        "about_license_url": tubr_repo_url,
        "mobile_about_repo_url": tubr_repo_url,
        "mobile_about_site_url": tubr_repo_url,
    }
    strings_files = sorted(glob.glob(os.path.join(unpacked, "res", "values*", "strings.xml")))
    assert strings_files, "No strings.xml files found!"
    newtube_re = re.compile(r"new\s*tube", re.IGNORECASE)
    string_tag_re = re.compile(r'(<string\b[^>]*\bname="([^"]+)"[^>]*>)([\s\S]*?)(</string>)')
    total_string_updates = 0
    files_updated = 0

    for sp in strings_files:
        with open(sp, "r", encoding="utf-8") as f:
            content = f.read()
        is_default = os.path.basename(os.path.dirname(sp)) == "values"
        file_updates = 0

        def _replace_str(m):
            nonlocal file_updates
            open_tag, key, inner, close_tag = m.groups()
            if is_default and key in url_overrides:
                file_updates += 1
                return f"{open_tag}{url_overrides[key]}{close_tag}"
            if is_default and key == "app_name":
                file_updates += 1
                return f"{open_tag}{app_name}{close_tag}"
            stripped = inner.strip().strip('"')
            if stripped.startswith("http://") or stripped.startswith("https://"):
                return m.group(0)
            updated_inner, count = newtube_re.subn(app_name, inner)
            if count:
                file_updates += count
                return f"{open_tag}{updated_inner}{close_tag}"
            return m.group(0)

        new_content = string_tag_re.sub(_replace_str, content)
        if file_updates:
            with open(sp, "w", encoding="utf-8") as f:
                f.write(new_content)
            files_updated += 1
            total_string_updates += file_updates

        # Verify valid XML and zero leftover non-URL NewTube strings.
        tree = ET.parse(sp)
        for elem in tree.getroot().findall("string"):
            txt = "".join(elem.itertext())
            stripped = txt.strip().strip('"')
            if stripped.startswith("http://") or stripped.startswith("https://"):
                continue
            assert not newtube_re.search(txt), (
                f"Leftover NewTube text in {sp} key={elem.attrib.get('name')}: {txt!r}"
            )
            assert "tubr.com" not in txt.lower() and "tubr.be" not in txt.lower(), (
                f"Corrupted YouTube URL in {sp} key={elem.attrib.get('name')}: {txt!r}"
            )

    default_strings = open(os.path.join(unpacked, "res", "values", "strings.xml"), encoding="utf-8").read()
    assert f'<string name="app_name">{app_name}</string>' in default_strings, "app_name was not updated!"
    print(f"  [rebrand] app_name={app_name}; updated {total_string_updates} NewTube->Tubr/URL entries across {files_updated} strings.xml files")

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

    # 4. Minimalist Red "T" adaptive icon VectorDrawables (all 9 themes + monochrome + v31 + 4 top bar logos) + legacy PNG densities.
    if branding_dir:
        drawable_src = os.path.join(branding_dir, "drawable")
        drawable_dst = os.path.join(unpacked, "res", "drawable")
        replaced_xmls = 0
        for fn in sorted(os.listdir(drawable_src)):
            if fn.endswith(".xml"):
                shutil.copy2(os.path.join(drawable_src, fn), os.path.join(drawable_dst, fn))
                replaced_xmls += 1
        assert replaced_xmls >= 15, f"Expected >= 15 branding drawable XMLs, got {replaced_xmls}"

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


def _escape_android_xml(val):
    s = val.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    s = s.replace("\\", "\\\\").replace("'", "\\'").replace('"', '\\"')
    s = s.replace("\r\n", "\n").replace("\n", "\\n")
    if s.startswith("@") or s.startswith("?"):
        s = "\\" + s
    if s and (s[0].isspace() or s[-1].isspace()):
        s = f'"{s}"'
    return s


def inject_locales(unpacked, locales_dir):
    import json
    import xml.etree.ElementTree as ET

    if not locales_dir or not os.path.isdir(locales_dir):
        print("  [i18n] No locales dir provided/found; skipping locale injection.")
        return

    # Read formatted="false" flags from default values/strings.xml so aapt2 never rejects literal '%'.
    default_tree = ET.parse(os.path.join(unpacked, "res", "values", "strings.xml"))
    unformatted_keys = {
        e.attrib["name"]
        for e in default_tree.getroot().findall("string")
        if e.attrib.get("formatted") == "false"
    }

    mapping = {
        "ru.json": ["values-ru"],
        "de.json": ["values-de"],
        "fr.json": ["values-fr"],
        "es.json": ["values-es"],
        "pt.json": ["values-pt", "values-pt-rBR", "values-pt-rPT"],
        "it.json": ["values-it"],
        "zh-rCN.json": ["values-zh-rCN", "values-zh"],
        "ja.json": ["values-ja"],
        "ko.json": ["values-ko"],
        "ar.json": ["values-ar"],
        "tr.json": ["values-tr"],
        "uk.json": ["values-uk"],
        "pl.json": ["values-pl"],
        "hi.json": ["values-hi"],
    }

    newtube_re = re.compile(r"new\s*tube", re.IGNORECASE)
    total_added = 0
    total_files = 0

    for filename, target_dirs in mapping.items():
        json_path = os.path.join(locales_dir, filename)
        if not os.path.isfile(json_path):
            raise RuntimeError(f"Missing required locale pack: {json_path}")
        with open(json_path, "r", encoding="utf-8") as f:
            data = json.load(f)
        for k, v in data.items():
            assert not newtube_re.search(v), f"Leftover NewTube in {filename}:{k}: {v!r}"

        for d in target_dirs:
            sp = os.path.join(unpacked, "res", d, "strings.xml")
            assert os.path.isfile(sp), f"Expected existing locale file {sp}"
            tree = ET.parse(sp)
            existing_keys = {e.attrib["name"] for e in tree.getroot().findall("string")}
            new_lines = []
            for k in sorted(data):
                if k in existing_keys:
                    continue
                esc = _escape_android_xml(data[k])
                fmt_attr = ' formatted="false"' if k in unformatted_keys else ""
                new_lines.append(f'    <string name="{k}"{fmt_attr}>{esc}</string>')
            if new_lines:
                with open(sp, "r", encoding="utf-8") as f:
                    raw = f.read()
                assert "</resources>" in raw, f"Missing </resources> in {sp}"
                insertion = "\n".join(new_lines) + "\n</resources>"
                raw = raw.replace("</resources>", insertion, 1)
                with open(sp, "w", encoding="utf-8") as f:
                    f.write(raw)
                # Verify XML validity immediately
                ET.parse(sp)
                total_added += len(new_lines)
                total_files += 1
            print(f"  [i18n] {d}: added {len(new_lines)} strings (from {filename})")

    # Polish native names inside supported_languages in res/values/arrays.xml
    arrays_path = os.path.join(unpacked, "res", "values", "arrays.xml")
    with open(arrays_path, "r", encoding="utf-8") as f:
        arrays = f.read()
    native_renames = {
        "<item>Arabic|ar</item>": "<item>العربية|ar</item>",
        "<item>Turkish|tr</item>": "<item>Türkçe|tr</item>",
        "<item>Hindi|hi</item>": "<item>हिन्दी|hi</item>",
        "<item>Indonesian|in</item>": "<item>Bahasa Indonesia|in</item>",
        "<item>Bengali|bn</item>": "<item>বাংলা|bn</item>",
    }
    for old, new in native_renames.items():
        if old in arrays:
            arrays = arrays.replace(old, new, 1)
    with open(arrays_path, "w", encoding="utf-8") as f:
        f.write(arrays)
    print(f"  [i18n] Total injected: {total_added} strings across {total_files} locale files (native names polished).")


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


def inject_settings_i18n(unpacked, settings_i18n_dir):
    if not settings_i18n_dir or not os.path.isdir(settings_i18n_dir):
        print("  [i18n] No settings-i18n dir provided/found; skipping.")
        return
    dst_dir = os.path.join(unpacked, "assets", "tubr_settings_i18n")
    os.makedirs(dst_dir, exist_ok=True)
    count = 0
    for fn in sorted(os.listdir(settings_i18n_dir)):
        if fn.endswith(".json"):
            shutil.copy2(os.path.join(settings_i18n_dir, fn), os.path.join(dst_dir, fn))
            count += 1
    assert count == 14, f"Expected 14 settings-i18n JSON files, copied {count}"
    print(f"  [i18n] Bundled {count} Settings translation dictionaries into assets/tubr_settings_i18n/")


def hook_settings_translator(unpacked):
    # 1. SettingsPageFragment.rebuild()
    spf = find_single(unpacked, "com/newtube/mobile/ui/settings/SettingsPageFragment.smali")

    def tx_spf(body):
        anchor = (
            "    invoke-static {v0, v1}, Lcom/newtube/mobile/ui/settings/SettingsPages;->build("
            "Landroid/content/Context;Ljava/lang/String;)Lcom/newtube/mobile/ui/settings/SettingsPages$Page;\n\n"
            "    move-result-object v0\n"
        )
        assert body.count(anchor) == 1, "Could not find unique SettingsPages.build in SettingsPageFragment.rebuild"
        inject = (
            anchor
            + "\n    invoke-virtual {p0}, Landroidx/fragment/app/Fragment;->requireContext()Landroid/content/Context;\n\n"
            + "    move-result-object v1\n\n"
            + "    invoke-static {v1, v0}, Lcom/newtube/mobile/ui/settings/SettingsTranslator;->translatePage("
            "Landroid/content/Context;Lcom/newtube/mobile/ui/settings/SettingsPages$Page;)Lcom/newtube/mobile/ui/settings/SettingsPages$Page;\n\n"
            + "    move-result-object v0\n"
        )
        return body.replace(anchor, inject, 1)

    replace_method_region(spf, "public rebuild()V", tx_spf)

    # 2. SettingsSearch.smali: wrap SettingsPages.build(v1, v12)
    ss = find_single(unpacked, "com/newtube/mobile/ui/settings/SettingsSearch.smali")
    with open(ss, "r", encoding="utf-8") as f:
        ss_txt = f.read()
    ss_anchor = (
        "    invoke-static {v1, v12}, Lcom/newtube/mobile/ui/settings/SettingsPages;->build("
        "Landroid/content/Context;Ljava/lang/String;)Lcom/newtube/mobile/ui/settings/SettingsPages$Page;\n\n"
        "    move-result-object v0\n"
    )
    assert ss_txt.count(ss_anchor) == 1, "Could not find unique SettingsPages.build in SettingsSearch.smali"
    ss_inject = (
        ss_anchor
        + "\n    invoke-static {v1, v0}, Lcom/newtube/mobile/ui/settings/SettingsTranslator;->translatePage("
        "Landroid/content/Context;Lcom/newtube/mobile/ui/settings/SettingsPages$Page;)Lcom/newtube/mobile/ui/settings/SettingsPages$Page;\n\n"
        + "    move-result-object v0\n"
    )
    with open(ss, "w", encoding="utf-8") as f:
        f.write(ss_txt.replace(ss_anchor, ss_inject, 1))
    print("  [hooked] SettingsSearch.smali :: SettingsPages.build")

    # 3. SettingsSearchFragment.smali: translate QUICK_SUGGESTIONS chips
    ssf = find_single(unpacked, "com/newtube/mobile/ui/settings/SettingsSearchFragment.smali")
    with open(ssf, "r", encoding="utf-8") as f:
        ssf_txt = f.read()
    ssf_anchor = "    sget-object v8, Lcom/newtube/mobile/ui/settings/SettingsSearchFragment;->QUICK_SUGGESTIONS:[Ljava/lang/String;\n"
    assert ssf_txt.count(ssf_anchor) == 1, "Could not find unique QUICK_SUGGESTIONS load in SettingsSearchFragment.smali"
    ssf_inject = (
        ssf_anchor
        + "\n    invoke-virtual {v0}, Landroidx/fragment/app/Fragment;->requireContext()Landroid/content/Context;\n\n"
        + "    move-result-object v9\n\n"
        + "    invoke-static {v9, v8}, Lcom/newtube/mobile/ui/settings/SettingsTranslator;->translateArray("
        "Landroid/content/Context;[Ljava/lang/String;)[Ljava/lang/String;\n\n"
        + "    move-result-object v8\n"
    )
    with open(ssf, "w", encoding="utf-8") as f:
        f.write(ssf_txt.replace(ssf_anchor, ssf_inject, 1))
    print("  [hooked] SettingsSearchFragment.smali :: QUICK_SUGGESTIONS")

    # 4. LocaleUpdater.smali: clear cached locale immediately when preferred language changes
    lu = find_single(unpacked, "com/liskovsoft/sharedutils/locale/LocaleUpdater.smali")

    def tx_lu(body):
        anchor = "    return-void\n"
        assert body.count(anchor) == 1, "Could not find unique return-void in LocaleUpdater.setPreferredLanguage"
        return body.replace(
            anchor,
            "    invoke-static {}, Lcom/liskovsoft/sharedutils/locale/LocaleUpdater;->clearCache()V\n\n" + anchor,
            1,
        )

    replace_method_region(lu, "public setPreferredLanguage(Ljava/lang/String;)V", tx_lu)


def patch_developer_build_flag(unpacked, enabled):
    path = find_single(unpacked, "com/newtube/mobile/ui/common/AntiBlockBuildFlags.smali")

    def tx(body):
        old = "    const/4 v0, 0x0\n"
        new = "    const/4 v0, 0x1\n"
        if not enabled:
            assert body.count(old) == 1, "Expected isDeveloperBuild() to default to 0x0"
            return body
        if body.count(old) != 1:
            raise RuntimeError("Could not find unique const/4 v0, 0x0 in AntiBlockBuildFlags.isDeveloperBuild")
        return body.replace(old, new, 1)

    replace_method_region(path, "public static isDeveloperBuild()Z", tx)
    print(f"  [flag] AntiBlockBuildFlags.isDeveloperBuild() = {enabled}")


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
    parser.add_argument("--app-name", default="Tubr")
    parser.add_argument("--update-repo", default="bananamanoficcialchild-sys/TUBR")
    parser.add_argument("--update-json-name", default="tubr.json")
    parser.add_argument("--branding-dir", default=None)
    parser.add_argument("--locales-dir", default=None)
    parser.add_argument("--settings-i18n-dir", default=None)
    parser.add_argument("--version-code", default="10000")
    parser.add_argument("--version-name", default="1.0.0")
    parser.add_argument("--developer-build", action="store_true", default=False)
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

        patch_manifest_keepalive_service(unpacked)
        rebrand_for_tubr(
            unpacked,
            args.package_name,
            args.app_name,
            args.update_repo,
            args.update_json_name,
            args.branding_dir,
        )
        rebrand_smali_ui_strings(unpacked, args.app_name)
        inject_locales(unpacked, args.locales_dir)
        inject_settings_i18n(unpacked, args.settings_i18n_dir)

        patch_developer_build_flag(unpacked, args.developer_build)
        hook_mobile_main_application(unpacked)
        hook_okhttp_commons(unpacked)
        hook_media_http_client(unpacked)
        hook_media3_source_factory(unpacked)
        hook_okhttp_warmer(unpacked)
        hook_shorts_speed(unpacked)
        hook_shorts_detection(unpacked)
        hook_shorts_offscreen_pause(unpacked)
        hook_glide_module(unpacked)
        hook_settings_page_fragment(unpacked)
        hook_player_pages(unpacked)
        hook_settings_pages_root(unpacked)
        hook_settings_translator(unpacked)
        hook_app_version_checker(unpacked)
        hook_launch_overlay(unpacked)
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
