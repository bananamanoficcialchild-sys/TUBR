package com.newtube.mobile.ui.settings;

import android.content.Context;
import android.os.Build;

import java.util.Locale;

/**
 * Lightweight built-in localization for Tubr's injected Anti-block Settings UI,
 * strategy picker, background keepalive notification, network-switch notices, and
 * Russian network auto-suggest dialog across 14 major world languages + English fallback.
 */
public final class AntiBlockStrings {
    public static final class Pack {
        public final String sectionHeader;
        public final String title;
        public final String summary;
        public final String testing;
        public final String testingStrategyFmt;
        public final String failedTitle;
        public final String failedMessage;
        public final String failedDetailFmt;
        public final String enabledFmt;
        public final String extraKeywords;
        public final String strategyRowTitle;
        public final String strategyRowSummaryFmt;
        public final String strategyAutoFind;
        public final String strategyPickerTitle;
        public final String suggestTitle;
        public final String suggestMessage;
        public final String suggestEnable;
        public final String suggestLater;
        public final String suggestNever;
        public final String bgNotifChannelName;
        public final String bgNotifActiveFmt;
        public final String bgNotifScanningFmt;
        public final String netSwitchTestingFmt;
        public final String netSwitchAppliedFmt;
        public final String shortsBgTitle;
        public final String shortsBgSummary;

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
                String bgNotifChannelName,
                String bgNotifActiveFmt,
                String bgNotifScanningFmt,
                String netSwitchTestingFmt,
                String netSwitchAppliedFmt,
                String shortsBgTitle,
                String shortsBgSummary) {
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
            this.bgNotifChannelName = bgNotifChannelName;
            this.bgNotifActiveFmt = bgNotifActiveFmt;
            this.bgNotifScanningFmt = bgNotifScanningFmt;
            this.netSwitchTestingFmt = netSwitchTestingFmt;
            this.netSwitchAppliedFmt = netSwitchAppliedFmt;
            this.shortsBgTitle = shortsBgTitle;
            this.shortsBgSummary = shortsBgSummary;
        }
    }

    private static final Pack EN = new Pack(
            "Connection & bypass",
            "Anti-block",
            "Encrypted DNS + built-in DPI bypass (disables QUIC, routes thumbnails & video). Automatically tests 5 strategies",
            "Testing anti-block connection\u2026",
            "Testing strategy %1$d/%2$d \u00b7 %3$s",
            "Anti-block couldn't connect",
            "Anti-block did not work or was extremely slow on this network. Please check your Wi-Fi or turn on a VPN, because the anti-blocker won't work when the network blocking is too advanced.",
            "Tested %1$d strategies (%2$s).",
            "Anti-block enabled: %1$s (%2$d ms, %3$d KB/s)",
            "anti block antiblock russia dpi bypass vpn throttle unblock slow strategy",
            "Bypass strategy",
            "Active: %1$s \u00b7 Tap to auto-tune or switch",
            "Auto-find best strategy (test all 5)",
            "Choose bypass strategy",
            "Slow or blocked connection",
            "Your connection to YouTube is failing or very slow on this Russian network. Turn on Anti-block to bypass throttling without a VPN?",
            "Turn on Anti-block",
            "Not now",
            "Don't ask again",
            "Anti-block background service",
            "Active: %1$s",
            "Scanning strategies (%1$d/%2$d)\u2026",
            "Network changed \u00b7 testing %1$d/%2$d: %3$s",
            "Network changed \u2192 %1$s (%2$d ms, %3$d KB/s)",
            "Background Shorts playback",
            "Keep Shorts playing when the screen turns off or you switch away (off by default)"
    );

    private static final Pack RU = new Pack(
            "Подключение и обход",
            "Антиблок",
            "Шифрованный DNS + обход DPI (отключает QUIC, охватывает видео и обложки). Автоподбор из 5 стратегий",
            "Проверка антиблока\u2026",
            "Проверка стратегии %1$d/%2$d \u00b7 %3$s",
            "Антиблок не смог подключиться",
            "Антиблок не сработал или работает слишком медленно в этой сети. Проверьте Wi-Fi или включите VPN, если блокировка сети слишком строгая.",
            "Проверено стратегий: %1$d (%2$s).",
            "Антиблок включён: %1$s (%2$d мс, %3$d КБ/с)",
            "антиблок обход блокировки россия dpi vpn замедление стратегия",
            "Стратегия обхода",
            "Активна: %1$s \u00b7 Нажмите для автоподбора или смены",
            "Автоподбор лучшей стратегии (тест всех 5)",
            "Выбор стратегии обхода",
            "Медленное или заблокированное соединение",
            "Соединение с YouTube не работает или очень медленное в российской сети. Включить антиблок для обхода замедления без VPN?",
            "Включить антиблок",
            "Не сейчас",
            "Больше не спрашивать",
            "Фоновая служба антиблока",
            "Активна: %1$s",
            "Подбор стратегий (%1$d/%2$d)\u2026",
            "Сеть изменилась \u00b7 тест %1$d/%2$d: %3$s",
            "Сеть изменилась \u2192 %1$s (%2$d мс, %3$d КБ/с)",
            "Фоновое воспроизведение Shorts",
            "Не ставить Shorts на паузу при выключении экрана или переключении приложений (по умолчанию выкл.)"
    );

    private static final Pack DE = new Pack(
            "Verbindung & Umgehung",
            "Anti-Block",
            "Verschlüsseltes DNS + DPI-Umgehung (deaktiviert QUIC, inkl. Videos & Vorschaubilder). Testet automatisch 5 Strategien",
            "Anti-Block-Verbindung wird getestet\u2026",
            "Teste Strategie %1$d/%2$d \u00b7 %3$s",
            "Anti-Block konnte keine Verbindung herstellen",
            "Anti-Block hat in diesem Netzwerk nicht funktioniert oder war extrem langsam. Prüfe dein WLAN oder aktiviere ein VPN, da die Netzsperre zu streng ist.",
            "%1$d Strategien getestet (%2$s).",
            "Anti-Block aktiviert: %1$s (%2$d ms, %3$d KB/s)",
            "antiblock sperre umgehung dpi vpn langsam russland strategie",
            "Umgehungsstrategie",
            "Aktiv: %1$s \u00b7 Tippen zum Anpassen",
            "Beste Strategie automatisch finden (alle 5)",
            "Umgehungsstrategie wählen",
            "Langsame oder blockierte Verbindung",
            "Deine Verbindung zu YouTube schlägt fehl oder ist in diesem russischen Netzwerk sehr langsam. Anti-Block aktivieren, um die Drosselung ohne VPN zu umgehen?",
            "Anti-Block aktivieren",
            "Jetzt nicht",
            "Nicht mehr fragen",
            "Anti-Block-Hintergrunddienst",
            "Aktiv: %1$s",
            "Suche Strategien (%1$d/%2$d)\u2026",
            "Netzwerk gewechselt \u00b7 teste %1$d/%2$d: %3$s",
            "Netzwerk gewechselt \u2192 %1$s (%2$d ms, %3$d KB/s)",
            "Shorts im Hintergrund abspielen",
            "Shorts weiterspielen, wenn der Bildschirm ausgeht oder du wechselst (standardmäßig aus)"
    );

    private static final Pack FR = new Pack(
            "Connexion et contournement",
            "Anti-blocage",
            "DNS chiffré + contournement DPI (désactive QUIC, couvre vidéos & miniatures). Teste 5 stratégies automatiquement",
            "Test de l'anti-blocage\u2026",
            "Test de la stratégie %1$d/%2$d \u00b7 %3$s",
            "Impossible de connecter l'anti-blocage",
            "L'anti-blocage n'a pas fonctionné ou était trop lent sur ce réseau. Vérifiez votre Wi-Fi ou activez un VPN si le blocage est trop avancé.",
            "%1$d stratégies testées (%2$s).",
            "Anti-blocage activé : %1$s (%2$d ms, %3$d Ko/s)",
            "antiblocage contournement dpi vpn lent russie strategie",
            "Stratégie de contournement",
            "Active : %1$s \u00b7 Appuyez pour régler ou changer",
            "Trouver la meilleure stratégie (test des 5)",
            "Choisir une stratégie",
            "Connexion lente ou bloquée",
            "Votre connexion à YouTube échoue ou est très lente sur ce réseau russe. Activer l'anti-blocage pour contourner le ralentissement sans VPN ?",
            "Activer l'anti-blocage",
            "Pas maintenant",
            "Ne plus demander",
            "Service en arrière-plan anti-blocage",
            "Active : %1$s",
            "Test des stratégies (%1$d/%2$d)\u2026",
            "Réseau changé \u00b7 test %1$d/%2$d : %3$s",
            "Réseau changé \u2192 %1$s (%2$d ms, %3$d Ko/s)",
            "Lecture des Shorts en arrière-plan",
            "Continuer la lecture des Shorts lorsque l'écran s'éteint ou que vous quittez l'app (désactivé par défaut)"
    );

    private static final Pack ES = new Pack(
            "Conexión y evasión",
            "Antibloqueo",
            "DNS cifrado + evasión DPI (desactiva QUIC, cubre vídeos y miniaturas). Prueba 5 estrategias automáticamente",
            "Probando conexión antibloqueo\u2026",
            "Probando estrategia %1$d/%2$d \u00b7 %3$s",
            "El antibloqueo no pudo conectarse",
            "El antibloqueo no funcionó o fue demasiado lento en esta red. Revisa tu Wi-Fi o activa una VPN si el bloqueo de red es demasiado avanzado.",
            "%1$d estrategias probadas (%2$s).",
            "Antibloqueo activado: %1$s (%2$d ms, %3$d KB/s)",
            "antibloqueo bloqueo dpi vpn lento rusia estrategia",
            "Estrategia de evasión",
            "Activa: %1$s \u00b7 Toca para ajustar o cambiar",
            "Buscar la mejor estrategia (probar las 5)",
            "Elegir estrategia de evasión",
            "Conexión lenta o bloqueada",
            "Tu conexión a YouTube falla o es muy lenta en esta red rusa. ¿Activar el antibloqueo para evitar la limitación sin VPN?",
            "Activar antibloqueo",
            "Ahora no",
            "No volver a preguntar",
            "Servicio en segundo plano antibloqueo",
            "Activa: %1$s",
            "Probando estrategias (%1$d/%2$d)\u2026",
            "Red cambiada \u00b7 test %1$d/%2$d: %3$s",
            "Red cambiada \u2192 %1$s (%2$d ms, %3$d KB/s)",
            "Reproducir Shorts en segundo plano",
            "Mantener los Shorts reproduciéndose al apagar la pantalla o cambiar de app (desactivado por defecto)"
    );

    private static final Pack PT = new Pack(
            "Conexão e desbloqueio",
            "Antibloqueio",
            "DNS criptografado + contorno DPI (desativa QUIC, cobre vídeos e miniaturas). Testa 5 estratégias automaticamente",
            "Testando conexão antibloqueio\u2026",
            "Testando estratégia %1$d/%2$d \u00b7 %3$s",
            "O antibloqueio não conseguiu conectar",
            "O antibloqueio não funcionou ou ficou muito lento nesta rede. Verifique o Wi-Fi ou ative uma VPN se o bloqueio for muito avançado.",
            "%1$d estratégias testadas (%2$s).",
            "Antibloqueio ativado: %1$s (%2$d ms, %3$d KB/s)",
            "antibloqueio desbloqueio dpi vpn lento russia estrategia",
            "Estratégia de desbloqueio",
            "Ativa: %1$s \u00b7 Toque para ajustar ou trocar",
            "Encontrar melhor estratégia (testar todas as 5)",
            "Escolher estratégia",
            "Conexão lenta ou bloqueada",
            "Sua conexão com o YouTube está falhando ou muito lenta nesta rede russa. Ativar o antibloqueio para contornar a limitação sem VPN?",
            "Ativar antibloqueio",
            "Agora não",
            "Não perguntar novamente",
            "Serviço em segundo plano antibloqueio",
            "Ativa: %1$s",
            "Testando estratégias (%1$d/%2$d)\u2026",
            "Rede alterada \u00b7 teste %1$d/%2$d: %3$s",
            "Rede alterada \u2192 %1$s (%2$d ms, %3$d KB/s)",
            "Reproduzir Shorts em segundo plano",
            "Continuar reproduzindo Shorts ao desligar a tela ou trocar de app (desativado por padrão)"
    );

    private static final Pack IT = new Pack(
            "Connessione e bypass",
            "Anti-blocco",
            "DNS crittografato + bypass DPI (disattiva QUIC, include video e miniature). Testa automaticamente 5 strategie",
            "Verifica connessione anti-blocco\u2026",
            "Test strategia %1$d/%2$d \u00b7 %3$s",
            "Impossibile connettere l'anti-blocco",
            "L'anti-blocco non ha funzionato o era troppo lento su questa rete. Controlla il Wi-Fi o attiva una VPN se il blocco è troppo avanzato.",
            "%1$d strategie testate (%2$s).",
            "Anti-blocco attivato: %1$s (%2$d ms, %3$d KB/s)",
            "antiblocco bypass dpi vpn lento russia strategia",
            "Strategia di bypass",
            "Attiva: %1$s \u00b7 Tocca per ottimizzare o cambiare",
            "Trova automaticamente la migliore (tutte e 5)",
            "Scegli strategia di bypass",
            "Connessione lenta o bloccata",
            "La connessione a YouTube non riesce o è molto lenta su questa rete russa. Attivare l'anti-blocco per aggirare il blocco senza VPN?",
            "Attiva anti-blocco",
            "Non ora",
            "Non chiedere più",
            "Servizio in background anti-blocco",
            "Attiva: %1$s",
            "Test strategie (%1$d/%2$d)\u2026",
            "Rete cambiata \u00b7 test %1$d/%2$d: %3$s",
            "Rete cambiata \u2192 %1$s (%2$d ms, %3$d KB/s)",
            "Riproduzione Shorts in background",
            "Continua a riprodurre gli Shorts quando lo schermo si spegne o cambi app (disattivato per impostazione predefinita)"
    );

    private static final Pack ZH = new Pack(
            "连接与绕过",
            "反封锁",
            "加密 DNS + DPI 绕过（禁用 QUIC，覆盖视频和缩略图）。自动测试 5 种策略",
            "正在测试反封锁连接\u2026",
            "正在测试策略 %1$d/%2$d \u00b7 %3$s",
            "反封锁无法连接",
            "反封锁在当前网络下无法工作或速度极慢。请检查 Wi-Fi 或开启 VPN，因为当前网络封锁过于严格。",
            "已测试 %1$d 种策略（%2$s）。",
            "已启用反封锁：%1$s (%2$d ms, %3$d KB/s)",
            "反封锁 绕过 俄罗斯 dpi vpn 慢 限速 策略",
            "绕过策略",
            "当前：%1$s \u00b7 点击自动优选或切换",
            "自动查找最佳策略（测试全部 5 种）",
            "选择绕过策略",
            "连接缓慢或被阻止",
            "在当前俄罗斯网络下，连接到 YouTube 失败或非常缓慢。是否开启反封锁以在不使用 VPN 的情况下绕过限速？",
            "开启反封锁",
            "暂不",
            "不再提示",
            "反封锁后台服务",
            "当前：%1$s",
            "正在扫描策略 (%1$d/%2$d)\u2026",
            "网络已切换 \u00b7 测试 %1$d/%2$d：%3$s",
            "网络已切换 \u2192 %1$s (%2$d ms, %3$d KB/s)",
            "后台播放 Shorts",
            "关闭屏幕或切换应用时继续播放 Shorts（默认关闭）"
    );

    private static final Pack JA = new Pack(
            "接続と回避",
            "アンチブロック",
            "暗号化DNS＋DPI回避（QUIC無効化・動画とサムネイル対応）。5個の戦略を自動テスト",
            "アンチブロック接続をテスト中\u2026",
            "戦略をテスト中 %1$d/%2$d \u00b7 %3$s",
            "アンチブロックに接続できませんでした",
            "このネットワークではアンチブロックが機能しないか、非常に低速でした。制限が高度なため、Wi-Fiを確認するかVPNをオンにしてください。",
            "%1$d個の戦略をテスト済み（%2$s）。",
            "アンチブロック有効: %1$s (%2$d ms, %3$d KB/s)",
            "アンチブロック 回避 dpi vpn ロシア 低速 戦略",
            "回避戦略",
            "現在: %1$s \u00b7 タップして自動調整・変更",
            "最適な戦略を自動検索（全5種テスト）",
            "回避戦略を選択",
            "接続が遅い、またはブロックされています",
            "このロシアのネットワークでYouTubeへの接続が失敗しているか非常に低速です。VPNなしで制限を回避するためにアンチブロックをオンにしますか？",
            "アンチブロックをオンにする",
            "今はしない",
            "今後表示しない",
            "アンチブロック バックグラウンドサービス",
            "有効: %1$s",
            "戦略をスキャン中 (%1$d/%2$d)\u2026",
            "ネットワーク変更 \u00b7 テスト %1$d/%2$d: %3$s",
            "ネットワーク変更 \u2192 %1$s (%2$d ms, %3$d KB/s)",
            "Shortsのバックグラウンド再生",
            "画面オフや他アプリへの切り替え時もShortsを再生し続ける（デフォルトはオフ）"
    );

    private static final Pack KO = new Pack(
            "연결 및 우회",
            "차단 우회",
            "암호화 DNS + DPI 우회(QUIC 비활성화, 동영상·썸네일 포함). 5개 전략 자동 테스트",
            "차단 우회 연결 테스트 중\u2026",
            "전략 테스트 중 %1$d/%2$d \u00b7 %3$s",
            "차단 우회 연결 실패",
            "이 네트워크에서 차단 우회가 작동하지 않거나 매우 느립니다. 차단이 너무 강력할 수 있으니 Wi-Fi를 확인하거나 VPN을 켜세요.",
            "%1$d개 전략 테스트됨 (%2$s).",
            "차단 우회 활성화: %1$s (%2$d ms, %3$d KB/s)",
            "차단우회 우회 러시아 dpi vpn 느림 전략",
            "우회 전략",
            "사용 중: %1$s \u00b7 탭하여 자동 탐색/변경",
            "최적 전략 자동 찾기 (5개 모두 테스트)",
            "우회 전략 선택",
            "느리거나 차단된 연결",
            "이 러시아 네트워크에서 YouTube 연결이 실패하거나 매우 느립니다. VPN 없이 제한을 우회하도록 차단 우회를 켤까요?",
            "차단 우회 켜기",
            "나중에",
            "다시 묻지 않기",
            "차단 우회 백그라운드 서비스",
            "활성: %1$s",
            "전략 스캔 중 (%1$d/%2$d)\u2026",
            "네트워크 변경 \u00b7 테스트 %1$d/%2$d: %3$s",
            "네트워크 변경 \u2192 %1$s (%2$d ms, %3$d KB/s)",
            "Shorts 백그라운드 재생",
            "화면이 꺼지거나 다른 화면으로 이동해도 Shorts 계속 재생 (기본값: 꺼짐)"
    );

    private static final Pack AR = new Pack(
            "الاتصال والتجاوز",
            "مكافحة الحجب",
            "DNS مشفر + تجاوز DPI (تعطيل QUIC، يشمل الفيديو والصور المصغرة). يختبر 5 استراتيجيات تلقائياً",
            "جارٍ اختبار اتصال مكافحة الحجب\u2026",
            "اختبار الاستراتيجية %1$d/%2$d \u00b7 %3$s",
            "تعذّر اتصال مكافحة الحجب",
            "لم تنجح مكافحة الحجب أو كانت بطيئة جداً على هذه الشبكة. يُرجى التحقق من Wi-Fi أو تشغيل VPN لأن الحجب متقدم جداً.",
            "تم اختبار %1$d استراتيجيات (%2$s).",
            "تم تفعيل مكافحة الحجب: %1$s (%2$d مللي ثانية، %3$d كيلوبايت/ث)",
            "حجب تجاوز روسيا dpi vpn بطيء استراتيجية",
            "استراتيجية التجاوز",
            "النشطة: %1$s \u00b7 اضغط للضبط التلقائي أو التغيير",
            "العثور تلقائياً على أفضل استراتيجية (اختبار 5)",
            "اختر استراتيجية التجاوز",
            "اتصال بطيء أو محجوب",
            "اتصالك بـ YouTube يفشل أو بطيء جداً على هذه الشبكة الروسية. هل تريد تفعيل مكافحة الحجب لتجاوز التقييد بدون VPN؟",
            "تفعيل مكافحة الحجب",
            "ليس الآن",
            "عدم السؤال مجدداً",
            "خدمة مكافحة الحجب بالخلفية",
            "نشط: %1$s",
            "فحص الاستراتيجيات (%1$d/%2$d)\u2026",
            "تغيرت الشبكة \u00b7 اختبار %1$d/%2$d: %3$s",
            "تغيرت الشبكة \u2192 %1$s (%2$d مللي ثانية، %3$d كيلوبايت/ث)",
            "تشغيل Shorts في الخلفية",
            "الاستمرار في تشغيل Shorts عند إطفاء الشاشة أو التبديل لتطبيق آخر (موقوف افتراضياً)"
    );

    private static final Pack TR = new Pack(
            "Bağlantı ve aşma",
            "Engel aşma",
            "Şifreli DNS + DPI aşma (QUIC kapalı, video ve küçük resimleri kapsar). 5 stratejiyi otomatik test eder",
            "Engel aşma bağlantısı test ediliyor\u2026",
            "Strateji test ediliyor %1$d/%2$d \u00b7 %3$s",
            "Engel aşma bağlanamadı",
            "Engel aşma bu ağda çalışmadı veya aşırı yavaştı. Ağ engeli çok gelişmiş olduğundan Wi-Fi bağlantınızı kontrol edin veya bir VPN açın.",
            "%1$d strateji test edildi (%2$s).",
            "Engel aşma etkin: %1$s (%2$d ms, %3$d KB/s)",
            "engel asma sansur rusya dpi vpn yavas strateji",
            "Aşma stratejisi",
            "Etkin: %1$s \u00b7 Otomatik ayar veya değişim için dokun",
            "En iyi stratejiyi otomatik bul (5'ini test et)",
            "Aşma stratejisi seç",
            "Yavaş veya engelli bağlantı",
            "Bu Rusya ağında YouTube bağlantınız başarısız oluyor veya çok yavaş. VPN olmadan kısıtlamayı aşmak için Engel aşma açılsın mı?",
            "Engel aşmayı aç",
            "Şimdi değil",
            "Bir daha sorma",
            "Engel aşma arka plan hizmeti",
            "Etkin: %1$s",
            "Stratejiler taranıyor (%1$d/%2$d)\u2026",
            "Ağ değişti \u00b7 test %1$d/%2$d: %3$s",
            "Ağ değişti \u2192 %1$s (%2$d ms, %3$d KB/s)",
            "Shorts arka plan oynatma",
            "Ekran kapandığında veya başka uygulamaya geçtiğinizde Shorts oynatmaya devam et (varsayılan kapalı)"
    );

    private static final Pack UK = new Pack(
            "Підключення та обхід",
            "Антиблок",
            "Шифрований DNS + обхід DPI (вимикає QUIC, охоплює відео й обкладинки). Автопідбір із 5 стратегій",
            "Перевірка антиблоку\u2026",
            "Перевірка стратегії %1$d/%2$d \u00b7 %3$s",
            "Антиблок не зміг підключитися",
            "Антиблок не спрацював або працює занадто повільно в цій мережі. Перевірте Wi-Fi або увімкніть VPN, якщо блокування занадто суворе.",
            "Перевірено стратегій: %1$d (%2$s).",
            "Антиблок увімкнено: %1$s (%2$d мс, %3$d КБ/с)",
            "антиблок обхід блокування dpi vpn повільно росія стратегія",
            "Стратегія обходу",
            "Активна: %1$s \u00b7 Натисніть для автопідбору або зміни",
            "Автопідбір найкращої стратегії (тест усіх 5)",
            "Вибір стратегії обходу",
            "Повільне або заблоковане з'єднання",
            "З'єднання з YouTube не працює або дуже повільне в цій російській мережі. Увімкнути антиблок для обходу обмежень без VPN?",
            "Увімкнути антиблок",
            "Не зараз",
            "Більше не питати",
            "Фонова служба антиблоку",
            "Активна: %1$s",
            "Підбір стратегій (%1$d/%2$d)\u2026",
            "Мережа змінилася \u00b7 тест %1$d/%2$d: %3$s",
            "Мережа змінилася \u2192 %1$s (%2$d мс, %3$d КБ/с)",
            "Фонове відтворення Shorts",
            "Не ставити Shorts на паузу при вимкненні екрана або перемиканні програм (типово вимк.)"
    );

    private static final Pack PL = new Pack(
            "Połączenie i obejście",
            "Antyblok",
            "Szyfrowany DNS + obejście DPI (wyłącza QUIC, obejmuje wideo i miniatury). Automatycznie testuje 5 strategii",
            "Testowanie połączenia antybloku\u2026",
            "Testowanie strategii %1$d/%2$d \u00b7 %3$s",
            "Antyblok nie mógł się połączyć",
            "Antyblok nie zadziałał lub był bardzo wolny w tej sieci. Sprawdź Wi-Fi lub włącz VPN, ponieważ blokada sieci jest zbyt zaawansowana.",
            "Przetestowano strategii: %1$d (%2$s).",
            "Antyblok włączony: %1$s (%2$d ms, %3$d KB/s)",
            "antyblok blokada obejscie dpi vpn wolne rosja strategia",
            "Strategia obejścia",
            "Aktywna: %1$s \u00b7 Dotknij, aby dobrać lub zmienić",
            "Automatycznie znajdź najlepszą (test 5)",
            "Wybierz strategię obejścia",
            "Wolne lub zablokowane połączenie",
            "Połączenie z YouTube nie działa lub jest bardzo wolne w tej rosyjskiej sieci. Włączyć antyblok, aby ominąć ograniczenia bez VPN?",
            "Włącz antyblok",
            "Nie teraz",
            "Nie pytaj ponownie",
            "Usługa antybloku w tle",
            "Aktywna: %1$s",
            "Skanowanie strategii (%1$d/%2$d)\u2026",
            "Zmiana sieci \u00b7 test %1$d/%2$d: %3$s",
            "Zmiana sieci \u2192 %1$s (%2$d ms, %3$d KB/s)",
            "Odtwarzanie Shorts w tle",
            "Odtwarzaj Shorts dalej po wyłączeniu ekranu lub przełączeniu aplikacji (domyślnie wył.)"
    );

    private static final Pack HI = new Pack(
            "कनेक्शन और बाईपास",
            "एंटी-ब्लॉक",
            "एन्क्रिप्टेड DNS + DPI बाईपास (QUIC बंद, वीडियो और थंबनेल सहित)। 5 रणनीतियों का स्वतः परीक्षण",
            "एंटी-ब्लॉक कनेक्शन की जाँच हो रही है\u2026",
            "रणनीति की जाँच %1$d/%2$d \u00b7 %3$s",
            "एंटी-ब्लॉक कनेक्ट नहीं हो सका",
            "इस नेटवर्क पर एंटी-ब्लॉक काम नहीं किया या बहुत धीमा था। कृपया अपना Wi-Fi जाँचें या VPN चालू करें।",
            "%1$d रणनीतियों की जाँच हुई (%2$s)।",
            "एंटी-ब्लॉक चालू: %1$s (%2$d ms, %3$d KB/s)",
            "एंटीब्लॉक बाईपास dpi vpn धीमा रूस रणनीति",
            "बाईपास रणनीति",
            "सक्रिय: %1$s \u00b7 ऑटो-ट्यून या बदलने के लिए टैप करें",
            "सर्वश्रेष्ठ रणनीति स्वतः खोजें (सभी 5 का परीक्षण)",
            "बाईपास रणनीति चुनें",
            "धीमा या ब्लॉक किया गया कनेक्शन",
            "इस रूसी नेटवर्क पर YouTube से कनेक्शन विफल हो रहा है या बहुत धीमा है। बिना VPN के सीमाएँ बाईपास करने के लिए एंटी-ब्लॉक चालू करें?",
            "एंटी-ब्लॉक चालू करें",
            "अभी नहीं",
            "फिर से न पूछें",
            "एंटी-ब्लॉक बैकग्राउंड सेवा",
            "सक्रिय: %1$s",
            "रणनीतियों की जाँच (%1$d/%2$d)\u2026",
            "नेटवर्क बदला \u00b7 जाँच %1$d/%2$d: %3$s",
            "नेटवर्क बदला \u2192 %1$s (%2$d ms, %3$d KB/s)",
            "बैकग्राउंड में Shorts प्लेबैक",
            "स्क्रीन बंद करने या अन्य ऐप पर जाने पर भी Shorts चलाते रहें (डिफ़ॉल्ट रूप से बंद)"
    );

    private AntiBlockStrings() {
    }

    public static Pack get(Context context) {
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
