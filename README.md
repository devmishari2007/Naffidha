# نفّذها — Naffidha

**تحكّم صوتي عربي بهاتفك: قل الأمر بالعربية فينفّذه على الجهاز**
**Arabic voice control for your phone: say the command, it runs on-device**

الوضع المحلي يعمل فورًا بلا أي مفتاح وبلا إنترنت ويفهم الكلام الطبيعي
باللهجة والفصحى. أوضاع الذكاء اختيارية وبمفتاحك أنت فقط.

Local mode works immediately with no key and no internet, understanding
natural dialect and formal Arabic. AI modes are optional and use only
your own key.

## المزايا / Features

- **مخطط محلي بلا مفتاح**: فتح التطبيقات، أوامر مركّبة متسلسلة،
  منبهات ومؤقتات، صوت/واي فاي/بلوتوث، اتصال برقم، بحث يوتيوب، وقاموس
  أسماء بديلة عربي/إنجليزي مع «هل تقصد؟» وتعلّم محلي.
- **Keyless local planner**: open apps, chained compound commands,
  alarms and timers, volume/Wi-Fi/Bluetooth, dial a number, YouTube
  search, and an Arabic/English alias dictionary with "did you mean?"
  and local learning.
- **ذكاء عند الحاجة (اختياري)**: إن لم يفهم المحلي، يخطط مزود نصي
  بمفتاحك (Groq/OpenRouter/Gemini) من أمرك وأسماء العناصر الظاهرة فقط،
  بلا لقطة شاشة، مع اختيار نموذج تلقائي من قائمة المزود الحية.
- **AI when needed (optional)**: if local parsing fails, a text provider
  with your key (Groq/OpenRouter/Gemini) plans from your command and the
  visible element names only — no screenshot — with automatic model
  selection from the provider's live list.
- **ذكاء بصري (اختياري)**: بمفتاح Gemini الخاص بك، حلقة خطوات بلقطة
  شاشة وعناصر مرقمة، وبطاقة تأكيد قبل أي خطوة حساسة.
- **Visual AI (optional)**: with your own Gemini key, a step loop using a
  screenshot and numbered elements, with a confirmation card before any
  sensitive step.
- **لاعب بيانو محلي (v1.3)**: «العب لعبة البيانو» يفتح Magic Tiles
  ويلعبها بمحرك رؤية بكسلات محلي سريع بلا أي نموذج ذكاء، مع معايرة
  محفوظة وشاشة عرض وتدريب داخل التطبيق. التقاط الشاشة بموافقة أندرويد
  كل جلسة، والإطارات تُحلَّل في الذاكرة ولا تُحفظ ولا تُرسل أبدًا.
- **Local piano player (v1.3)**: "play the piano game" opens Magic
  Tiles and plays it with a fast local pixel-vision engine and no AI
  model, with saved calibration and an in-app demo/training screen.
  Screen capture needs Android consent each session; frames are
  analysed in memory and never saved or sent.

## الخصوصية وحدود الأمان / Privacy and safety limits

اقرأ هذا القسم قبل التثبيت؛ التطبيق يستخدم خدمة إمكانية الوصول لتنفيذ
أوامرك، وهذا صلاحية قوية.

Read this before installing; the app uses an accessibility service to
carry out your commands, which is a powerful permission.

- **لا كتابة كلمات مرور أو رموز تحقق أبدًا**: عند أي حقل كلمة مرور أو
  رمز، يتوقف التطبيق ويطلب منك إدخاله بنفسك. لا استثناء.
- **Never types passwords or verification codes**: at any password or
  code field the app stops and asks you to enter it yourself. No
  exceptions.
- **الخطوات الخطرة تحتاج تأكيدك**: الإرسال والدفع والحذف والتثبيت
  وأمثالها تعرض بطاقة تأكيد قبل التنفيذ (يمكنك تعطيلها من الإعدادات
  على مسؤوليتك).
- **Dangerous steps need your confirmation**: sending, paying, deleting,
  installing and similar actions show a confirmation card first (you can
  disable it in settings, at your own risk).
- **الوضع المحلي لا يرسل شيئًا**: لا إنترنت ولا حساب. مفاتيح الذكاء
  مفاتيحك أنت، تُحفظ مشفّرة على الجهاز (AES-GCM عبر Android Keystore)
  ولا تُضمَّن أي مفاتيح في التطبيق.
- **Local mode sends nothing**: no internet, no account. AI keys are your
  own, stored encrypted on-device (AES-GCM via Android Keystore); no keys
  are bundled with the app.
- **ما يُرسل في أوضاع الذكاء فقط**: الوضع النصي يرسل أمرك وأسماء
  العناصر الظاهرة؛ الوضع البصري يرسل لقطة شاشة أثناء المهمة فقط،
  وكلاهما لمزودك بمفتاحك. لا تسجيل للنصوص التي تكتبها.
- **What AI modes send, and only then**: text mode sends your command and
  visible element names; visual mode sends a screenshot during the task
  only — both to your provider with your key. Text you type is not
  recorded.
- الصلاحيات: ميكروفون لأوامرك الصوتية، إمكانية وصول للتنفيذ، رسم فوق
  التطبيقات للحبة العائمة وبطاقات التأكيد، قائمة التطبيقات لمطابقة
  الأسماء على الجهاز، إنترنت لأوضاع الذكاء الاختيارية فقط، ومنبهات.
  لاعب البيانو يضيف خدمة أمامية وإشعارات لجلسة اللعب فقط، مع موافقة
  التقاط شاشة من أندرويد كل جلسة.
- Permissions: microphone for your voice commands, accessibility to act,
  draw-over-apps for the floating pill and confirmation cards, app list to
  match names on-device, internet only for the optional AI modes, and
  alarms. The piano player adds a foreground service and notifications
  for the play session only, with Android screen-capture consent each
  session.

نفّذها أداة شخصية لهاتفك أنت؛ لا تستخدمها للتحكم بهاتف شخص آخر دون
علمه وموافقته الصريحة.

Naffidha is a personal tool for your own phone; do not use it to control
someone else's phone without their knowledge and explicit consent.

## البناء / Building

المتطلبات: JDK 17 وAndroid SDK (build-tools 34). البناء بدون Gradle:

Requirements: JDK 17 and the Android SDK (build-tools 34). No Gradle:

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
./build.sh            # ينتج Naffidha.apk / produces Naffidha.apk
```

عند أول بناء يولّد السكربت مفتاح توقيع خاصًا بك (`naffidha-release.p12`
و`signing.properties`) — احتفظ بهما خارج Git ولا تشاركهما؛ بدونهما لا
يمكن تحديث نسخة مثبتة بمفتاح مختلف.

On first build the script generates your own signing key
(`naffidha-release.p12` and `signing.properties`) — keep both out of Git
and never share them; without them an installed copy cannot be updated
under a different key.

## المطوّر والتواصل / Developer and contact

**Dev Mishari** — قسم «معلوماتي» داخل التطبيق يجمع روابط التواصل:
واتساب، تيليغرام [@TheLoneSpider](https://t.me/TheLoneSpider)،
قناة تيليغرام [TheLoneSpiderDev](https://t.me/TheLoneSpiderDev)،
إنستغرام [@dev_mishari](https://instagram.com/dev_mishari)،
يوتيوب [@thelonespiderdev](https://youtube.com/@thelonespiderdev)،
وGitHub: [devmishari2007/Naffidha](https://github.com/devmishari2007/Naffidha).

**Dev Mishari** — the in-app "About the developer" section collects
the contact links: WhatsApp, Telegram
[@TheLoneSpider](https://t.me/TheLoneSpider), Telegram channel
[TheLoneSpiderDev](https://t.me/TheLoneSpiderDev), Instagram
[@dev_mishari](https://instagram.com/dev_mishari), YouTube
[@thelonespiderdev](https://youtube.com/@thelonespiderdev), and
GitHub: [devmishari2007/Naffidha](https://github.com/devmishari2007/Naffidha).

## الرخصة / License

MIT — انظر [LICENSE](LICENSE). / MIT — see [LICENSE](LICENSE).

`build.sh` يشغّل اختبارات المضيف أولًا ثم يبني. / `build.sh` runs the
host tests first, then builds.
