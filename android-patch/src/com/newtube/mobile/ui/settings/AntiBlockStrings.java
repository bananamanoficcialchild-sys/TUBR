package com.newtube.mobile.ui.settings;

import android.content.Context;
import android.os.Build;

import java.util.Locale;

/**
 * Lightweight built-in localization for Tubr's injected Anti-block Settings UI,
 * strategy picker, temporary benchmark mini-update, and Russian network auto-suggest dialog.
 * Switches automatically with the device / app locale across 14 major world languages + English fallback.
 */
final class AntiBlockStrings {
    static final class Pack {
        final String sectionHeader;
        final String title;
        final String summary;
        final String testing;
        final String testingStrategyFmt;
        final String failedTitle;
        final String failedMessage;
        final String failedDetailFmt;
        final String enabledFmt;
        final String extraKeywords;
        final String strategyRowTitle;
        final String strategyRowSummaryFmt;
        final String strategyAutoFind;
        final String strategyPickerTitle;
        final String suggestTitle;
        final String suggestMessage;
        final String suggestEnable;
        final String suggestLater;
        final String suggestNever;
        // TEMPORARY BENCHMARK MINI-UPDATE (v1.0.12) - DELETE IN v1.0.13
        final String benchmarkRowTitle;
        final String benchmarkRowSummary;
        final String benchmarkVpnTitle;
        final String benchmarkVpnMessage;
        final String benchmarkRunAnyway;
        final String benchmarkProgressFmt;
        final String benchmarkDoneTitle;
        final String benchmarkShareFile;
        final String benchmarkApplyBest;
        final String benchmarkSavedFmt;

        Pack(
                String sectionHeader,
                String title,
                String summary,
                String testing,
                String testingStrategyFmt,
                String failedTitle,
                String failedMessage,
                String failedDetailFmt,
                String enabledFmt,
                String extraKeywords,
                String strategyRowTitle,
                String strategyRowSummaryFmt,
                String strategyAutoFind,
                String strategyPickerTitle,
                String suggestTitle,
                String suggestMessage,
                String suggestEnable,
                String suggestLater,
                String suggestNever,
                String benchmarkRowTitle,
                String benchmarkRowSummary,
                String benchmarkVpnTitle,
                String benchmarkVpnMessage,
                String benchmarkRunAnyway,
                String benchmarkProgressFmt,
                String benchmarkDoneTitle,
                String benchmarkShareFile,
                String benchmarkApplyBest,
                String benchmarkSavedFmt) {
            this.sectionHeader = sectionHeader;
            this.title = title;
            this.summary = summary;
            this.testing = testing;
            this.testingStrategyFmt = testingStrategyFmt;
            this.failedTitle = failedTitle;
            this.failedMessage = failedMessage;
            this.failedDetailFmt = failedDetailFmt;
            this.enabledFmt = enabledFmt;
            this.extraKeywords = extraKeywords;
            this.strategyRowTitle = strategyRowTitle;
            this.strategyRowSummaryFmt = strategyRowSummaryFmt;
            this.strategyAutoFind = strategyAutoFind;
            this.strategyPickerTitle = strategyPickerTitle;
            this.suggestTitle = suggestTitle;
            this.suggestMessage = suggestMessage;
            this.suggestEnable = suggestEnable;
            this.suggestLater = suggestLater;
            this.suggestNever = suggestNever;
            this.benchmarkRowTitle = benchmarkRowTitle;
            this.benchmarkRowSummary = benchmarkRowSummary;
            this.benchmarkVpnTitle = benchmarkVpnTitle;
            this.benchmarkVpnMessage = benchmarkVpnMessage;
            this.benchmarkRunAnyway = benchmarkRunAnyway;
            this.benchmarkProgressFmt = benchmarkProgressFmt;
            this.benchmarkDoneTitle = benchmarkDoneTitle;
            this.benchmarkShareFile = benchmarkShareFile;
            this.benchmarkApplyBest = benchmarkApplyBest;
            this.benchmarkSavedFmt = benchmarkSavedFmt;
        }
    }

    private static final Pack EN = new Pack(
            "Connection & bypass",
            "Anti-block",
            "Encrypted DNS + built-in DPI bypass (disables QUIC, routes thumbnails & video). Automatically tests 51 strategies",
            "Testing anti-block connection\u2026",
            "Testing strategy %1$d/%2$d\u2026\n%3$s",
            "Anti-block couldn't connect",
            "Anti-block did not work or was extremely slow on this network. Please check your Wi-Fi or turn on a VPN, because the anti-blocker won't work when the network blocking is too advanced.",
            "Tested %1$d strategies (%2$s).",
            "Anti-block enabled: %1$s (%2$d ms, %3$d KB/s)",
            "anti block antiblock russia dpi bypass vpn throttle unblock slow strategy benchmark",
            "Bypass strategy",
            "Active: %1$s \u00b7 Tap to auto-tune or switch",
            "Auto-find best strategy (test all 51)",
            "Choose bypass strategy",
            "Slow or blocked connection",
            "Your connection to YouTube is failing or very slow on this Russian network. Turn on Anti-block to bypass throttling without a VPN?",
            "Turn on Anti-block",
            "Not now",
            "Don't ask again",
            "Benchmark all strategies (export file)",
            "Temporary test: measures all 52 strategies & saves a JSON report",
            "VPN is currently ON",
            "Your VPN is active. Turn OFF your VPN first so the benchmark measures your real network blocking instead of the VPN tunnel.",
            "Run anyway",
            "Benchmarking %1$d/%2$d \u00b7 Passed: %3$d\n%4$s\nBest: %5$s",
            "Benchmark complete",
            "Share file",
            "Apply #1",
            "Saved to: %1$s"
    );

    private static final Pack RU = new Pack(
            "Подключение и обход",
            "Антиблок",
            "Шифрованный DNS + обход DPI (отключает QUIC, охватывает видео и обложки). Автоподбор из 51 стратегии",
            "Проверка антиблока\u2026",
            "Проверка стратегии %1$d/%2$d\u2026\n%3$s",
            "Антиблок не смог подключиться",
            "Антиблок не сработал или работает слишком медленно в этой сети. Проверьте Wi-Fi или включите VPN, если блокировка сети слишком строгая.",
            "Проверено стратегий: %1$d (%2$s).",
            "Антиблок включён: %1$s (%2$d мс, %3$d КБ/с)",
            "антиблок обход блокировки россия dpi vpn замедление стратегия бенчмарк тест",
            "Стратегия обхода",
            "Активна: %1$s \u00b7 Нажмите для автоподбора или смены",
            "Автоподбор лучшей стратегии (тест всех 51)",
            "Выбор стратегии обхода",
            "Медленное или заблокированное соединение",
            "Соединение с YouTube не работает или очень медленное в российской сети. Включить антиблок для обхода замедления без VPN?",
            "Включить антиблок",
            "Не сейчас",
            "Больше не спрашивать",
            "Бенчмарк всех стратегий (экспорт файла)",
            "Временный тест: проверяет все 52 стратегии и сохраняет JSON-отчёт",
            "Сейчас включён VPN",
            "VPN активен. Сначала выключите VPN, чтобы бенчмарк измерил реальную блокировку сети, а не туннель VPN.",
            "Всё равно запустить",
            "Тест %1$d/%2$d \u00b7 Прошло: %3$d\n%4$s\nЛучшая: %5$s",
            "Бенчмарк завершён",
            "Поделиться файлом",
            "Применить №1",
            "Сохранено в: %1$s"
    );

    private static final Pack DE = new Pack(
            "Verbindung & Umgehung",
            "Anti-Block",
            "Verschlüsseltes DNS + DPI-Umgehung (deaktiviert QUIC, inkl. Videos & Vorschaubilder). Testet automatisch 51 Strategien",
            "Anti-Block-Verbindung wird getestet\u2026",
            "Teste Strategie %1$d/%2$d\u2026\n%3$s",
            "Anti-Block konnte keine Verbindung herstellen",
            "Anti-Block hat in diesem Netzwerk nicht funktioniert oder war extrem langsam. Prüfe dein WLAN oder aktiviere ein VPN, da die Netzsperre zu streng ist.",
            "%1$d Strategien getestet (%2$s).",
            "Anti-Block aktiviert: %1$s (%2$d ms, %3$d KB/s)",
            "antiblock sperre umgehung dpi vpn langsam russland strategie benchmark",
            "Umgehungsstrategie",
            "Aktiv: %1$s \u00b7 Tippen zum Anpassen",
            "Beste Strategie automatisch finden (alle 51)",
            "Umgehungsstrategie wählen",
            "Langsame oder blockierte Verbindung",
            "Deine Verbindung zu YouTube schlägt fehl oder ist in diesem russischen Netzwerk sehr langsam. Anti-Block aktivieren, um die Drosselung ohne VPN zu umgehen?",
            "Anti-Block aktivieren",
            "Jetzt nicht",
            "Nicht mehr fragen",
            "Alle Strategien testen (Datei exportieren)",
            "Temporärer Test: misst alle 52 Strategien & speichert JSON-Bericht",
            "VPN ist derzeit aktiv",
            "Dein VPN ist eingeschaltet. Schalte es zuerst aus, damit der Benchmark dein echtes Netzwerk misst.",
            "Trotzdem starten",
            "Teste %1$d/%2$d \u00b7 Bestanden: %3$d\n%4$s\nBeste: %5$s",
            "Benchmark abgeschlossen",
            "Datei teilen",
            "#1 anwenden",
            "Gespeichert unter: %1$s"
    );

    private static final Pack FR = new Pack(
            "Connexion et contournement",
            "Anti-blocage",
            "DNS chiffré + contournement DPI (désactive QUIC, couvre vidéos & miniatures). Teste 51 stratégies automatiquement",
            "Test de l'anti-blocage\u2026",
            "Test de la stratégie %1$d/%2$d\u2026\n%3$s",
            "Impossible de connecter l'anti-blocage",
            "L'anti-blocage n'a pas fonctionné ou était trop lent sur ce réseau. Vérifiez votre Wi-Fi ou activez un VPN si le blocage est trop avancé.",
            "%1$d stratégies testées (%2$s).",
            "Anti-blocage activé : %1$s (%2$d ms, %3$d Ko/s)",
            "antiblocage contournement dpi vpn lent russie strategie benchmark",
            "Stratégie de contournement",
            "Active : %1$s \u00b7 Appuyez pour régler ou changer",
            "Trouver la meilleure stratégie (test des 51)",
            "Choisir une stratégie",
            "Connexion lente ou bloquée",
            "Votre connexion à YouTube échoue ou est très lente sur ce réseau russe. Activer l'anti-blocage pour contourner le ralentissement sans VPN ?",
            "Activer l'anti-blocage",
            "Pas maintenant",
            "Ne plus demander",
            "Tester toutes les stratégies (exporter)",
            "Test temporaire : mesure les 52 stratégies et enregistre un rapport JSON",
            "Le VPN est activé",
            "Votre VPN est actif. Désactivez-le d'abord pour mesurer votre vrai réseau.",
            "Lancer quand même",
            "Test %1$d/%2$d \u00b7 Réussis : %3$d\n%4$s\nMeilleure : %5$s",
            "Test terminé",
            "Partager le fichier",
            "Appliquer n°1",
            "Enregistré dans : %1$s"
    );

    private static final Pack ES = new Pack(
            "Conexión y evasión",
            "Antibloqueo",
            "DNS cifrado + evasión DPI (desactiva QUIC, cubre vídeos y miniaturas). Prueba 51 estrategias automáticamente",
            "Probando conexión antibloqueo\u2026",
            "Probando estrategia %1$d/%2$d\u2026\n%3$s",
            "El antibloqueo no pudo conectarse",
            "El antibloqueo no funcionó o fue demasiado lento en esta red. Revisa tu Wi-Fi o activa una VPN si el bloqueo de red es demasiado avanzado.",
            "%1$d estrategias probadas (%2$s).",
            "Antibloqueo activado: %1$s (%2$d ms, %3$d KB/s)",
            "antibloqueo bloqueo dpi vpn lento rusia estrategia benchmark",
            "Estrategia de evasión",
            "Activa: %1$s \u00b7 Toca para ajustar o cambiar",
            "Buscar la mejor estrategia (probar las 51)",
            "Elegir estrategia de evasión",
            "Conexión lenta o bloqueada",
            "Tu conexión a YouTube falla o es muy lenta en esta red rusa. ¿Activar el antibloqueo para evitar la limitación sin VPN?",
            "Activar antibloqueo",
            "Ahora no",
            "No volver a preguntar",
            "Probar todas las estrategias (exportar archivo)",
            "Prueba temporal: mide las 52 estrategias y guarda un informe JSON",
            "La VPN está activada",
            "Tu VPN está activa. Desactívala primero para medir el bloqueo real de tu red.",
            "Ejecutar igualmente",
            "Probando %1$d/%2$d \u00b7 OK: %3$d\n%4$s\nMejor: %5$s",
            "Prueba completada",
            "Compartir archivo",
            "Aplicar #1",
            "Guardado en: %1$s"
    );

    private static final Pack PT = new Pack(
            "Conexão e desbloqueio",
            "Antibloqueio",
            "DNS criptografado + contorno DPI (desativa QUIC, cobre vídeos e miniaturas). Testa 51 estratégias automaticamente",
            "Testando conexão antibloqueio\u2026",
            "Testando estratégia %1$d/%2$d\u2026\n%3$s",
            "O antibloqueio não conseguiu conectar",
            "O antibloqueio não funcionou ou ficou muito lento nesta rede. Verifique o Wi-Fi ou ative uma VPN se o bloqueio for muito avançado.",
            "%1$d estratégias testadas (%2$s).",
            "Antibloqueio ativado: %1$s (%2$d ms, %3$d KB/s)",
            "antibloqueio desbloqueio dpi vpn lento russia estrategia benchmark",
            "Estratégia de desbloqueio",
            "Ativa: %1$s \u00b7 Toque para ajustar ou trocar",
            "Encontrar melhor estratégia (testar todas as 51)",
            "Escolher estratégia",
            "Conexão lenta ou bloqueada",
            "Sua conexão com o YouTube está falhando ou muito lenta nesta rede russa. Ativar o antibloqueio para contornar a limitação sem VPN?",
            "Ativar antibloqueio",
            "Agora não",
            "Não perguntar novamente",
            "Testar todas as estratégias (exportar arquivo)",
            "Teste temporário: mede todas as 52 estratégias e salva um relatório JSON",
            "VPN está ativada",
            "Sua VPN está ativa. Desative-a primeiro para medir sua rede real.",
            "Executar mesmo assim",
            "Testando %1$d/%2$d \u00b7 OK: %3$d\n%4$s\nMelhor: %5$s",
            "Teste concluído",
            "Compartilhar arquivo",
            "Aplicar #1",
            "Salvo em: %1$s"
    );

    private static final Pack IT = new Pack(
            "Connessione e bypass",
            "Anti-blocco",
            "DNS crittografato + bypass DPI (disattiva QUIC, include video e miniature). Testa automaticamente 51 strategie",
            "Verifica connessione anti-blocco\u2026",
            "Test strategia %1$d/%2$d\u2026\n%3$s",
            "Impossibile connettere l'anti-blocco",
            "L'anti-blocco non ha funzionato o era troppo lento su questa rete. Controlla il Wi-Fi o attiva una VPN se il blocco è troppo avanzato.",
            "%1$d strategie testate (%2$s).",
            "Anti-blocco attivato: %1$s (%2$d ms, %3$d KB/s)",
            "antiblocco bypass dpi vpn lento russia strategia benchmark",
            "Strategia di bypass",
            "Attiva: %1$s \u00b7 Tocca per ottimizzare o cambiare",
            "Trova automaticamente la migliore (tutte e 51)",
            "Scegli strategia di bypass",
            "Connessione lenta o bloccata",
            "La connessione a YouTube non riesce o è molto lenta su questa rete russa. Attivare l'anti-blocco per aggirare il blocco senza VPN?",
            "Attiva anti-blocco",
            "Non ora",
            "Non chiedere più",
            "Benchmark tutte le strategie (esporta file)",
            "Test temporaneo: misura tutte le 52 strategie e salva un report JSON",
            "VPN attualmente attiva",
            "La VPN è attiva. Disattivala prima per misurare la tua rete reale.",
            "Esegui comunque",
            "Test %1$d/%2$d \u00b7 OK: %3$d\n%4$s\nMigliore: %5$s",
            "Benchmark completato",
            "Condividi file",
            "Applica #1",
            "Salvato in: %1$s"
    );

    private static final Pack ZH = new Pack(
            "连接与绕过",
            "反封锁",
            "加密 DNS + DPI 绕过（禁用 QUIC，覆盖视频和缩略图）。自动测试 51 种策略",
            "正在测试反封锁连接\u2026",
            "正在测试策略 %1$d/%2$d\u2026\n%3$s",
            "反封锁无法连接",
            "反封锁在当前网络下无法工作或速度极慢。请检查 Wi-Fi 或开启 VPN，因为当前网络封锁过于严格。",
            "已测试 %1$d 种策略（%2$s）。",
            "已启用反封锁：%1$s (%2$d ms, %3$d KB/s)",
            "反封锁 绕过 俄罗斯 dpi vpn 慢 限速 策略 基准测试",
            "绕过策略",
            "当前：%1$s \u00b7 点击自动优选或切换",
            "自动查找最佳策略（测试全部 51 种）",
            "选择绕过策略",
            "连接缓慢或被阻止",
            "在当前俄罗斯网络下，连接到 YouTube 失败或非常缓慢。是否开启反封锁以在不使用 VPN 的情况下绕过限速？",
            "开启反封锁",
            "暂不",
            "不再提示",
            "测试全部策略（导出文件）",
            "临时测试：测量全部 52 种策略并保存 JSON 报告",
            "VPN 当前已开启",
            "您的 VPN 正在运行。请先关闭 VPN，以便测出真实网络环境。",
            "仍然运行",
            "正在测试 %1$d/%2$d \u00b7 通过: %3$d\n%4$s\n最佳: %5$s",
            "基准测试完成",
            "分享文件",
            "应用第 1 名",
            "已保存至：%1$s"
    );

    private static final Pack JA = new Pack(
            "接続と回避",
            "アンチブロック",
            "暗号化DNS＋DPI回避（QUIC無効化・動画とサムネイル対応）。51個の戦略を自動テスト",
            "アンチブロック接続をテスト中\u2026",
            "戦略をテスト中 %1$d/%2$d\u2026\n%3$s",
            "アンチブロックに接続できませんでした",
            "このネットワークではアンチブロックが機能しないか、非常に低速でした。制限が高度なため、Wi-Fiを確認するかVPNをオンにしてください。",
            "%1$d個の戦略をテスト済み（%2$s）。",
            "アンチブロック有効: %1$s (%2$d ms, %3$d KB/s)",
            "アンチブロック 回避 dpi vpn ロシア 低速 戦略 ベンチマーク",
            "回避戦略",
            "現在: %1$s \u00b7 タップして自動調整・変更",
            "最適な戦略を自動検索（全51種テスト）",
            "回避戦略を選択",
            "接続が遅い、またはブロックされています",
            "このロシアのネットワークでYouTubeへの接続が失敗しているか非常に低速です。VPNなしで制限を回避するためにアンチブロックをオンにしますか？",
            "アンチブロックをオンにする",
            "今はしない",
            "今後表示しない",
            "全戦略をベンチマーク（ファイル出力）",
            "一時テスト: 全52戦略を計測しJSONレポートを保存",
            "VPNがオンになっています",
            "VPNが有効です。実際のネットワークを測定するため、先にVPNをオフにしてください。",
            "このまま実行",
            "計測中 %1$d/%2$d \u00b7 成功: %3$d\n%4$s\n最良: %5$s",
            "ベンチマーク完了",
            "ファイルを共有",
            "1位を適用",
            "保存先: %1$s"
    );

    private static final Pack KO = new Pack(
            "연결 및 우회",
            "차단 우회",
            "암호화 DNS + DPI 우회(QUIC 비활성화, 동영상·썸네일 포함). 51개 전략 자동 테스트",
            "차단 우회 연결 테스트 중\u2026",
            "전략 테스트 중 %1$d/%2$d\u2026\n%3$s",
            "차단 우회 연결 실패",
            "이 네트워크에서 차단 우회가 작동하지 않거나 매우 느립니다. 차단이 너무 강력할 수 있으니 Wi-Fi를 확인하거나 VPN을 켜세요.",
            "%1$d개 전략 테스트됨 (%2$s).",
            "차단 우회 활성화: %1$s (%2$d ms, %3$d KB/s)",
            "차단우회 우회 러시아 dpi vpn 느림 전략 벤치마크",
            "우회 전략",
            "사용 중: %1$s \u00b7 탭하여 자동 탐색/변경",
            "최적 전략 자동 찾기 (51개 모두 테스트)",
            "우회 전략 선택",
            "느리거나 차단된 연결",
            "이 러시아 네트워크에서 YouTube 연결이 실패하거나 매우 느립니다. VPN 없이 제한을 우회하도록 차단 우회를 켤까요?",
            "차단 우회 켜기",
            "나중에",
            "다시 묻지 않기",
            "모든 전략 벤치마크 (파일 내보내기)",
            "임시 테스트: 52개 전략을 모두 측정하고 JSON 보고서 저장",
            "VPN이 켜져 있습니다",
            "VPN이 활성화되어 있습니다. 실제 네트워크를 측정하려면 먼저 VPN을 끄세요.",
            "그래도 실행",
            "측정 중 %1$d/%2$d \u00b7 통과: %3$d\n%4$s\n최고: %5$s",
            "벤치마크 완료",
            "파일 공유",
            "1위 적용",
            "저장 위치: %1$s"
    );

    private static final Pack AR = new Pack(
            "الاتصال والتجاوز",
            "مكافحة الحجب",
            "DNS مشفر + تجاوز DPI (تعطيل QUIC، يشمل الفيديو والصور المصغرة). يختبر 51 استراتيجية تلقائياً",
            "جارٍ اختبار اتصال مكافحة الحجب\u2026",
            "اختبار الاستراتيجية %1$d/%2$d\u2026\n%3$s",
            "تعذّر اتصال مكافحة الحجب",
            "لم تنجح مكافحة الحجب أو كانت بطيئة جداً على هذه الشبكة. يُرجى التحقق من Wi-Fi أو تشغيل VPN لأن الحجب متقدم جداً.",
            "تم اختبار %1$d استراتيجيات (%2$s).",
            "تم تفعيل مكافحة الحجب: %1$s (%2$d مللي ثانية، %3$d كيلوبايت/ث)",
            "حجب تجاوز روسيا dpi vpn بطيء استراتيجية قياس",
            "استراتيجية التجاوز",
            "النشطة: %1$s \u00b7 اضغط للضبط التلقائي أو التغيير",
            "العثور تلقائياً على أفضل استراتيجية (اختبار 51)",
            "اختر استراتيجية التجاوز",
            "اتصال بطيء أو محجوب",
            "اتصالك بـ YouTube يفشل أو بطيء جداً على هذه الشبكة الروسية. هل تريد تفعيل مكافحة الحجب لتجاوز التقييد بدون VPN؟",
            "تفعيل مكافحة الحجب",
            "ليس الآن",
            "عدم السؤال مجدداً",
            "اختبار جميع الاستراتيجيات (تصدير ملف)",
            "اختبار مؤقت: يقيس جميع الاستراتيجيات الـ 52 ويحفظ تقرير JSON",
            "VPN قيد التشغيل حالياً",
            "اتصال VPN نشط. يُرجى إيقاف VPN أولاً لقياس الشبكة الحقيقية.",
            "تشغيل على أي حال",
            "قياس %1$d/%2$d \u00b7 ناجح: %3$d\n%4$s\nالأفضل: %5$s",
            "اكتمل القياس",
            "مشاركة الملف",
            "تطبيق #1",
            "تم الحفظ في: %1$s"
    );

    private static final Pack TR = new Pack(
            "Bağlantı ve aşma",
            "Engel aşma",
            "Şifreli DNS + DPI aşma (QUIC kapalı, video ve küçük resimleri kapsar). 51 stratejiyi otomatik test eder",
            "Engel aşma bağlantısı test ediliyor\u2026",
            "Strateji test ediliyor %1$d/%2$d\u2026\n%3$s",
            "Engel aşma bağlanamadı",
            "Engel aşma bu ağda çalışmadı veya aşırı yavaştı. Ağ engeli çok gelişmiş olduğundan Wi-Fi bağlantınızı kontrol edin veya bir VPN açın.",
            "%1$d strateji test edildi (%2$s).",
            "Engel aşma etkin: %1$s (%2$d ms, %3$d KB/s)",
            "engel asma sansur rusya dpi vpn yavas strateji benchmark",
            "Aşma stratejisi",
            "Etkin: %1$s \u00b7 Otomatik ayar veya değişim için dokun",
            "En iyi stratejiyi otomatik bul (51 strateji)",
            "Aşma stratejisi seç",
            "Yavaş veya engelli bağlantı",
            "Bu Rusya ağında YouTube bağlantınız başarısız oluyor veya çok yavaş. VPN olmadan kısıtlamayı aşmak için Engel aşma açılsın mı?",
            "Engel aşmayı aç",
            "Şimdi değil",
            "Bir daha sorma",
            "Tüm stratejileri ölç (dosya dışa aktar)",
            "Geçici test: 52 stratejiyi ölçer ve JSON raporu kaydeder",
            "VPN şu anda açık",
            "VPN aktif. Gerçek ağ engelini ölçmek için önce VPN'i kapatın.",
            "Yine de çalıştır",
            "Ölçülüyor %1$d/%2$d \u00b7 Geçen: %3$d\n%4$s\nEn iyi: %5$s",
            "Ölçüm tamamlandı",
            "Dosyayı paylaş",
            "1.'yi uygula",
            "Kaydedildi: %1$s"
    );

    private static final Pack UK = new Pack(
            "Підключення та обхід",
            "Антиблок",
            "Шифрований DNS + обхід DPI (вимикає QUIC, охоплює відео й обкладинки). Автопідбір із 51 стратегії",
            "Перевірка антиблоку\u2026",
            "Перевірка стратегії %1$d/%2$d\u2026\n%3$s",
            "Антиблок не зміг підключитися",
            "Антиблок не спрацював або працює занадто повільно в цій мережі. Перевірте Wi-Fi або увімкніть VPN, якщо блокування занадто суворе.",
            "Перевірено стратегій: %1$d (%2$s).",
            "Антиблок увімкнено: %1$s (%2$d мс, %3$d КБ/с)",
            "антиблок обхід блокування dpi vpn повільно росія стратегія бенчмарк",
            "Стратегія обходу",
            "Активна: %1$s \u00b7 Натисніть для автопідбору або зміни",
            "Автопідбір найкращої стратегії (тест усіх 51)",
            "Вибір стратегії обходу",
            "Повільне або заблоковане з'єднання",
            "З'єднання з YouTube не працює або дуже повільне в цій російській мережі. Увімкнути антиблок для обходу обмежень без VPN?",
            "Увімкнути антиблок",
            "Не зараз",
            "Більше не питати",
            "Бенчмарк усіх стратегій (експорт файлу)",
            "Тимчасовий тест: перевіряє всі 52 стратегії та зберігає JSON-звіт",
            "Зараз увімкнено VPN",
            "VPN активний. Спочатку вимкніть VPN, щоб виміряти реальну мережу.",
            "Усе одно запустити",
            "Тест %1$d/%2$d \u00b7 Пройшло: %3$d\n%4$s\nНайкраща: %5$s",
            "Бенчмарк завершено",
            "Поділитися файлом",
            "Застосувати №1",
            "Збережено в: %1$s"
    );

    private static final Pack PL = new Pack(
            "Połączenie i obejście",
            "Antyblok",
            "Szyfrowany DNS + obejście DPI (wyłącza QUIC, obejmuje wideo i miniatury). Automatycznie testuje 51 strategii",
            "Testowanie połączenia antybloku\u2026",
            "Testowanie strategii %1$d/%2$d\u2026\n%3$s",
            "Antyblok nie mógł się połączyć",
            "Antyblok nie zadziałał lub był bardzo wolny w tej sieci. Sprawdź Wi-Fi lub włącz VPN, ponieważ blokada sieci jest zbyt zaawansowana.",
            "Przetestowano strategii: %1$d (%2$s).",
            "Antyblok włączony: %1$s (%2$d ms, %3$d KB/s)",
            "antyblok blokada obejscie dpi vpn wolne rosja strategia benchmark",
            "Strategia obejścia",
            "Aktywna: %1$s \u00b7 Dotknij, aby dobrać lub zmienić",
            "Automatycznie znajdź najlepszą (test 51)",
            "Wybierz strategię obejścia",
            "Wolne lub zablokowane połączenie",
            "Połączenie z YouTube nie działa lub jest bardzo wolne w tej rosyjskiej sieci. Włączyć antyblok, aby ominąć ograniczenia bez VPN?",
            "Włącz antyblok",
            "Nie teraz",
            "Nie pytaj ponownie",
            "Benchmark wszystkich strategii (eksport pliku)",
            "Test tymczasowy: mierzy wszystkie 52 strategie i zapisuje raport JSON",
            "VPN jest obecnie włączony",
            "Twój VPN jest aktywny. Wyłącz go najpierw, aby zmierzyć rzeczywistą sieć.",
            "Uruchom mimo to",
            "Test %1$d/%2$d \u00b7 OK: %3$d\n%4$s\nNajlepsza: %5$s",
            "Benchmark zakończony",
            "Udostępnij plik",
            "Zastosuj #1",
            "Zapisano w: %1$s"
    );

    private static final Pack HI = new Pack(
            "कनेक्शन और बाईपास",
            "एंटी-ब्लॉक",
            "एन्क्रिप्टेड DNS + DPI बाईपास (QUIC बंद, वीडियो और थंबनेल सहित)। 51 रणनीतियों का स्वतः परीक्षण",
            "एंटी-ब्लॉक कनेक्शन की जाँच हो रही है\u2026",
            "रणनीति की जाँच %1$d/%2$d\u2026\n%3$s",
            "एंटी-ब्लॉक कनेक्ट नहीं हो सका",
            "इस नेटवर्क पर एंटी-ब्लॉक काम नहीं किया या बहुत धीमा था। कृपया अपना Wi-Fi जाँचें या VPN चालू करें।",
            "%1$d रणनीतियों की जाँच हुई (%2$s)।",
            "एंटी-ब्लॉक चालू: %1$s (%2$d ms, %3$d KB/s)",
            "एंटीब्लॉक बाईपास dpi vpn धीमा रूस रणनीति बेंचमार्क",
            "बाईपास रणनीति",
            "सक्रिय: %1$s \u00b7 ऑटो-ट्यून या बदलने के लिए टैप करें",
            "सर्वश्रेष्ठ रणनीति स्वतः खोजें (सभी 51 का परीक्षण)",
            "बाईपास रणनीति चुनें",
            "धीमा या ब्लॉक किया गया कनेक्शन",
            "इस रूसी नेटवर्क पर YouTube से कनेक्शन विफल हो रहा है या बहुत धीमा है। बिना VPN के सीमाएँ बाईपास करने के लिए एंटी-ब्लॉक चालू करें?",
            "एंटी-ब्लॉक चालू करें",
            "अभी नहीं",
            "फिर से न पूछें",
            "सभी रणनीतियों का बेंचमार्क (फ़ाइल निर्यात करें)",
            "अस्थायी परीक्षण: सभी 52 रणनीतियों को मापकर JSON रिपोर्ट सहेजता है",
            "VPN अभी चालू है",
            "आपका VPN सक्रिय है। वास्तविक नेटवर्क जाँचने के लिए पहले VPN बंद करें।",
            "फिर भी चलाएँ",
            "परीक्षण %1$d/%2$d \u00b7 सफल: %3$d\n%4$s\nसर्वश्रेष्ठ: %5$s",
            "बेंचमार्क पूर्ण",
            "फ़ाइल साझा करें",
            "#1 लागू करें",
            "सहेजा गया: %1$s"
    );

    private AntiBlockStrings() {
    }

    static Pack get(Context context) {
        String lang = resolveLanguage(context);
        switch (lang) {
            case "ru":
                return RU;
            case "de":
                return DE;
            case "fr":
                return FR;
            case "es":
                return ES;
            case "pt":
                return PT;
            case "it":
                return IT;
            case "zh":
                return ZH;
            case "ja":
                return JA;
            case "ko":
                return KO;
            case "ar":
                return AR;
            case "tr":
                return TR;
            case "uk":
                return UK;
            case "pl":
                return PL;
            case "hi":
                return HI;
            default:
                return EN;
        }
    }

    private static String resolveLanguage(Context context) {
        try {
            if (context != null && context.getResources() != null && context.getResources().getConfiguration() != null) {
                Locale loc = Build.VERSION.SDK_INT >= 24
                        ? context.getResources().getConfiguration().getLocales().get(0)
                        : context.getResources().getConfiguration().locale;
                if (loc != null && loc.getLanguage() != null && !loc.getLanguage().isEmpty()) {
                    return loc.getLanguage().toLowerCase(Locale.ROOT);
                }
            }
        } catch (Throwable ignored) {
        }
        Locale def = Locale.getDefault();
        return def != null && def.getLanguage() != null ? def.getLanguage().toLowerCase(Locale.ROOT) : "en";
    }
}
