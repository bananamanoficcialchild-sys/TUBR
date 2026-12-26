package com.newtube.mobile.ui.settings;

import android.content.Context;
import android.os.Build;

import java.util.Locale;

/**
 * Lightweight built-in localization for Tubr's injected Anti-block Settings UI
 * and Russian network auto-suggest dialog. Switches automatically with the
 * device / app locale across 14 major world languages + English fallback.
 */
final class AntiBlockStrings {
    static final class Pack {
        final String sectionHeader;
        final String title;
        final String summary;
        final String testing;
        final String failedTitle;
        final String failedMessage;
        final String enabledFmt;
        final String extraKeywords;
        final String suggestTitle;
        final String suggestMessage;
        final String suggestEnable;
        final String suggestLater;
        final String suggestNever;

        Pack(
                String sectionHeader,
                String title,
                String summary,
                String testing,
                String failedTitle,
                String failedMessage,
                String enabledFmt,
                String extraKeywords,
                String suggestTitle,
                String suggestMessage,
                String suggestEnable,
                String suggestLater,
                String suggestNever) {
            this.sectionHeader = sectionHeader;
            this.title = title;
            this.summary = summary;
            this.testing = testing;
            this.failedTitle = failedTitle;
            this.failedMessage = failedMessage;
            this.enabledFmt = enabledFmt;
            this.extraKeywords = extraKeywords;
            this.suggestTitle = suggestTitle;
            this.suggestMessage = suggestMessage;
            this.suggestEnable = suggestEnable;
            this.suggestLater = suggestLater;
            this.suggestNever = suggestNever;
        }
    }

    private static final Pack EN = new Pack(
            "Connection & bypass",
            "Anti-block",
            "Encrypted DNS + built-in DPI bypass engine with automatic strategy switching. Slightly slower; tested before enabling",
            "Testing anti-block connection\u2026",
            "Anti-block couldn't connect",
            "Anti-block did not work or was extremely slow on this network. Please check your Wi-Fi or turn on a VPN, because the anti-blocker won't work when the network blocking is too advanced.",
            "Anti-block enabled via %1$s (%2$d ms, %3$d KB/s)",
            "anti block antiblock russia dpi bypass vpn throttle unblock slow",
            "Slow or blocked connection",
            "Your connection to YouTube is failing or very slow on this Russian network. Turn on Anti-block to bypass throttling without a VPN?",
            "Turn on Anti-block",
            "Not now",
            "Don't ask again"
    );

    private static final Pack RU = new Pack(
            "Подключение и обход",
            "Антиблок",
            "Шифрованный DNS + встроенный обход DPI с автовыбором стратегии. Чуть медленнее; проверяется перед включением",
            "Проверка антиблока\u2026",
            "Антиблок не смог подключиться",
            "Антиблок не сработал или работает слишком медленно в этой сети. Проверьте Wi-Fi или включите VPN, если блокировка сети слишком строгая.",
            "Антиблок включён через %1$s (%2$d мс, %3$d КБ/с)",
            "антиблок обход блокировки россия dpi vpn замедление",
            "Медленное или заблокированное соединение",
            "Соединение с YouTube не работает или очень медленное в российской сети. Включить антиблок для обхода замедления без VPN?",
            "Включить антиблок",
            "Не сейчас",
            "Больше не спрашивать"
    );

    private static final Pack DE = new Pack(
            "Verbindung & Umgehung",
            "Anti-Block",
            "Verschlüsseltes DNS + integrierte DPI-Umgehung mit automatischem Strategiewechsel. Etwas langsamer; wird vor Aktivierung getestet",
            "Anti-Block-Verbindung wird getestet\u2026",
            "Anti-Block konnte keine Verbindung herstellen",
            "Anti-Block hat in diesem Netzwerk nicht funktioniert oder war extrem langsam. Prüfe dein WLAN oder aktiviere ein VPN, da die Netzsperre zu streng ist.",
            "Anti-Block aktiviert über %1$s (%2$d ms, %3$d KB/s)",
            "antiblock sperre umgehung dpi vpn langsam russland",
            "Langsame oder blockierte Verbindung",
            "Deine Verbindung zu YouTube schlägt fehl oder ist in diesem russischen Netzwerk sehr langsam. Anti-Block aktivieren, um die Drosselung ohne VPN zu umgehen?",
            "Anti-Block aktivieren",
            "Jetzt nicht",
            "Nicht mehr fragen"
    );

    private static final Pack FR = new Pack(
            "Connexion et contournement",
            "Anti-blocage",
            "DNS chiffré + moteur intégré de contournement DPI avec changement automatique de stratégie. Légèrement plus lent ; testé avant activation",
            "Test de l'anti-blocage\u2026",
            "Impossible de connecter l'anti-blocage",
            "L'anti-blocage n'a pas fonctionné ou était trop lent sur ce réseau. Vérifiez votre Wi-Fi ou activez un VPN si le blocage est trop avancé.",
            "Anti-blocage activé via %1$s (%2$d ms, %3$d Ko/s)",
            "antiblocage contournement dpi vpn lent russie",
            "Connexion lente ou bloquée",
            "Votre connexion à YouTube échoue ou est très lente sur ce réseau russe. Activer l'anti-blocage pour contourner le ralentissement sans VPN ?",
            "Activer l'anti-blocage",
            "Pas maintenant",
            "Ne plus demander"
    );

    private static final Pack ES = new Pack(
            "Conexión y evasión",
            "Antibloqueo",
            "DNS cifrado + motor integrado para evitar DPI con cambio automático de estrategia. Algo más lento; se prueba antes de activarse",
            "Probando conexión antibloqueo\u2026",
            "El antibloqueo no pudo conectarse",
            "El antibloqueo no funcionó o fue demasiado lento en esta red. Revisa tu Wi-Fi o activa una VPN si el bloqueo de red es demasiado avanzado.",
            "Antibloqueo activado vía %1$s (%2$d ms, %3$d KB/s)",
            "antibloqueo bloqueo dpi vpn lento rusia",
            "Conexión lenta o bloqueada",
            "Tu conexión a YouTube falla o es muy lenta en esta red rusa. ¿Activar el antibloqueo para evitar la limitación sin VPN?",
            "Activar antibloqueo",
            "Ahora no",
            "No volver a preguntar"
    );

    private static final Pack PT = new Pack(
            "Conexão e desbloqueio",
            "Antibloqueio",
            "DNS criptografado + motor integrado contra DPI com troca automática de estratégia. Um pouco mais lento; testado antes de ativar",
            "Testando conexão antibloqueio\u2026",
            "O antibloqueio não conseguiu conectar",
            "O antibloqueio não funcionou ou ficou muito lento nesta rede. Verifique o Wi-Fi ou ative uma VPN se o bloqueio for muito avançado.",
            "Antibloqueio ativado via %1$s (%2$d ms, %3$d KB/s)",
            "antibloqueio desbloqueio dpi vpn lento russia",
            "Conexão lenta ou bloqueada",
            "Sua conexão com o YouTube está falhando ou muito lenta nesta rede russa. Ativar o antibloqueio para contornar a limitação sem VPN?",
            "Ativar antibloqueio",
            "Agora não",
            "Não perguntar novamente"
    );

    private static final Pack IT = new Pack(
            "Connessione e bypass",
            "Anti-blocco",
            "DNS crittografato + motore integrato di bypass DPI con cambio automatico strategia. Leggermente più lento; testato prima dell'attivazione",
            "Verifica connessione anti-blocco\u2026",
            "Impossibile connettere l'anti-blocco",
            "L'anti-blocco non ha funzionato o era troppo lento su questa rete. Controlla il Wi-Fi o attiva una VPN se il blocco è troppo avanzato.",
            "Anti-blocco attivato tramite %1$s (%2$d ms, %3$d KB/s)",
            "antiblocco bypass dpi vpn lento russia",
            "Connessione lenta o bloccata",
            "La connessione a YouTube non riesce o è molto lenta su questa rete russa. Attivare l'anti-blocco per aggirare il blocco senza VPN?",
            "Attiva anti-blocco",
            "Non ora",
            "Non chiedere più"
    );

    private static final Pack ZH = new Pack(
            "连接与绕过",
            "反封锁",
            "加密 DNS + 内置 DPI 绕过引擎，支持自动切换策略。速度略慢；启用前会先测试",
            "正在测试反封锁连接\u2026",
            "反封锁无法连接",
            "反封锁在当前网络下无法工作或速度极慢。请检查 Wi-Fi 或开启 VPN，因为当前网络封锁过于严格。",
            "已通过 %1$s 启用反封锁 (%2$d ms, %3$d KB/s)",
            "反封锁 绕过 俄罗斯 dpi vpn 慢 限速",
            "连接缓慢或被阻止",
            "在当前俄罗斯网络下，连接到 YouTube 失败或非常缓慢。是否开启反封锁以在不使用 VPN 的情况下绕过限速？",
            "开启反封锁",
            "暂不",
            "不再提示"
    );

    private static final Pack JA = new Pack(
            "接続と回避",
            "アンチブロック",
            "暗号化DNS＋内蔵DPI回避エンジン（戦略の自動切替付き）。やや低速になりますが、有効化前にテストします",
            "アンチブロック接続をテスト中\u2026",
            "アンチブロックに接続できませんでした",
            "このネットワークではアンチブロックが機能しないか、非常に低速でした。制限が高度なため、Wi-Fiを確認するかVPNをオンにしてください。",
            "%1$s 経由でアンチブロックを有効化しました (%2$d ms, %3$d KB/s)",
            "アンチブロック 回避 dpi vpn ロシア 低速",
            "接続が遅い、またはブロックされています",
            "このロシアのネットワークでYouTubeへの接続が失敗しているか非常に低速です。VPNなしで制限を回避するためにアンチブロックをオンにしますか？",
            "アンチブロックをオンにする",
            "今はしない",
            "今後表示しない"
    );

    private static final Pack KO = new Pack(
            "연결 및 우회",
            "차단 우회",
            "암호화 DNS + 자동 전략 전환 내장 DPI 우회 엔진. 약간 느릴 수 있으며 활성화 전 테스트합니다",
            "차단 우회 연결 테스트 중\u2026",
            "차단 우회 연결 실패",
            "이 네트워크에서 차단 우회가 작동하지 않거나 매우 느립니다. 차단이 너무 강력할 수 있으니 Wi-Fi를 확인하거나 VPN을 켜세요.",
            "%1$s 통해 차단 우회 활성화됨 (%2$d ms, %3$d KB/s)",
            "차단우회 우회 러시아 dpi vpn 느림",
            "느리거나 차단된 연결",
            "이 러시아 네트워크에서 YouTube 연결이 실패하거나 매우 느립니다. VPN 없이 제한을 우회하도록 차단 우회를 켤까요?",
            "차단 우회 켜기",
            "나중에",
            "다시 묻지 않기"
    );

    private static final Pack AR = new Pack(
            "الاتصال والتجاوز",
            "مكافحة الحجب",
            "DNS مشفر + محرك مدمج لتجاوز DPI مع تبديل تلقائي للاستراتيجية. أبطأ قليلاً؛ يتم اختباره قبل التفعيل",
            "جارٍ اختبار اتصال مكافحة الحجب\u2026",
            "تعذّر اتصال مكافحة الحجب",
            "لم تنجح مكافحة الحجب أو كانت بطيئة جداً على هذه الشبكة. يُرجى التحقق من Wi-Fi أو تشغيل VPN لأن الحجب متقدم جداً.",
            "تم تفعيل مكافحة الحجب عبر %1$s (%2$d مللي ثانية، %3$d كيلوبايت/ث)",
            "حجب تجاوز روسيا dpi vpn بطيء",
            "اتصال بطيء أو محجوب",
            "اتصالك بـ YouTube يفشل أو بطيء جداً على هذه الشبكة الروسية. هل تريد تفعيل مكافحة الحجب لتجاوز التقييد بدون VPN؟",
            "تفعيل مكافحة الحجب",
            "ليس الآن",
            "عدم السؤال مجدداً"
    );

    private static final Pack TR = new Pack(
            "Bağlantı ve aşma",
            "Engel aşma",
            "Şifreli DNS + otomatik strateji değiştirmeli yerleşik DPI aşma motoru. Biraz daha yavaş; etkinleştirmeden önce test edilir",
            "Engel aşma bağlantısı test ediliyor\u2026",
            "Engel aşma bağlanamadı",
            "Engel aşma bu ağda çalışmadı veya aşırı yavaştı. Ağ engeli çok gelişmiş olduğundan Wi-Fi bağlantınızı kontrol edin veya bir VPN açın.",
            "Engel aşma %1$s ile etkinleştirildi (%2$d ms, %3$d KB/s)",
            "engel asma sansur rusya dpi vpn yavas",
            "Yavaş veya engelli bağlantı",
            "Bu Rusya ağında YouTube bağlantınız başarısız oluyor veya çok yavaş. VPN olmadan kısıtlamayı aşmak için Engel aşma açılsın mı?",
            "Engel aşmayı aç",
            "Şimdi değil",
            "Bir daha sorma"
    );

    private static final Pack UK = new Pack(
            "Підключення та обхід",
            "Антиблок",
            "Шифрований DNS + вбудований обхід DPI з автовибором стратегії. Трохи повільніше; перевіряється перед увімкненням",
            "Перевірка антиблоку\u2026",
            "Антиблок не зміг підключитися",
            "Антиблок не спрацював або працює занадто повільно в цій мережі. Перевірте Wi-Fi або увімкніть VPN, якщо блокування занадто суворе.",
            "Антиблок увімкнено через %1$s (%2$d мс, %3$d КБ/с)",
            "антиблок обхід блокування dpi vpn повільно росія",
            "Повільне або заблоковане з'єднання",
            "З'єднання з YouTube не працює або дуже повільне в цій російській мережі. Увімкнути антиблок для обходу обмежень без VPN?",
            "Увімкнути антиблок",
            "Не зараз",
            "Більше не питати"
    );

    private static final Pack PL = new Pack(
            "Połączenie i obejście",
            "Antyblok",
            "Szyfrowany DNS + wbudowany silnik obejścia DPI z automatyczną zmianą strategii. Nieco wolniejsze; testowane przed włączeniem",
            "Testowanie połączenia antybloku\u2026",
            "Antyblok nie mógł się połączyć",
            "Antyblok nie zadziałał lub był bardzo wolny w tej sieci. Sprawdź Wi-Fi lub włącz VPN, ponieważ blokada sieci jest zbyt zaawansowana.",
            "Antyblok włączony przez %1$s (%2$d ms, %3$d KB/s)",
            "antyblok blokada obejscie dpi vpn wolne rosja",
            "Wolne lub zablokowane połączenie",
            "Połączenie z YouTube nie działa lub jest bardzo wolne w tej rosyjskiej sieci. Włączyć antyblok, aby ominąć ograniczenia bez VPN?",
            "Włącz antyblok",
            "Nie teraz",
            "Nie pytaj ponownie"
    );

    private static final Pack HI = new Pack(
            "कनेक्शन और बाईपास",
            "एंटी-ब्लॉक",
            "एन्क्रिप्टेड DNS + स्वतः रणनीति बदलने वाला DPI बाईपास इंजन। थोड़ा धीमा; चालू करने से पहले परीक्षण किया जाता है",
            "एंटी-ब्लॉक कनेक्शन की जाँच हो रही है\u2026",
            "एंटी-ब्लॉक कनेक्ट नहीं हो सका",
            "इस नेटवर्क पर एंटी-ब्लॉक काम नहीं किया या बहुत धीमा था। कृपया अपना Wi-Fi जाँचें या VPN चालू करें।",
            "%1$s के माध्यम से एंटी-ब्लॉक चालू हुआ (%2$d ms, %3$d KB/s)",
            "एंटीब्लॉक बाईपास dpi vpn धीमा रूस",
            "धीमा या ब्लॉक किया गया कनेक्शन",
            "इस रूसी नेटवर्क पर YouTube से कनेक्शन विफल हो रहा है या बहुत धीमा है। बिना VPN के सीमाएँ बाईपास करने के लिए एंटी-ब्लॉक चालू करें?",
            "एंटी-ब्लॉक चालू करें",
            "अभी नहीं",
            "फिर से न पूछें"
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
