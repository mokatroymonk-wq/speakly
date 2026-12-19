# Speakly

رفيق محادثة بالصوت لتعلم الإنجليزية. بتتكلم، التطبيق يسمعك ويرد عليك بالصوت، ويصحح لك بهدوء.

الإصدار الحالي: **0.5** (Android 9+).

## تحميل

اللينك الثابت (بيجيب آخر نسخة دايمًا):

https://github.com/mokatroymonk-wq/speakly/releases/latest/download/speakly.apk

## الجديد في 0.5

- **ردود أسرع:** الـworker بيبدأ بأسرع موديل، ويقفل التفكير، ويحدد 8 ثواني لكل محاولة، وينتقل للموديل اللي بعده في أي خطأ أو تعليق.
- **إعدادات أبسط:** قسم «عن التطبيق» بقى سطرين بس، وأي كلام تقني اتشال من اللي بيظهر للمستخدم.

## جديد 0.4

- **مفيش مفتاح Gemini جوه التطبيق.** التطبيق بيكلم خدمة Speakly الصغيرة (Cloudflare Worker اسمها `speakly-api`) وهي اللي بتحط المفتاح وتكلم Gemini. المفتاح متسجل في الـWorker كـsecret بس.
- **حماية:** كل طلب لازم يكون معاه هيدر `x-speakly-token`، والـworker يرفض غيره بـ401. فيه كمان حد بسيط 30 طلب في الدقيقة لكل IP.
- **رسالة واضحة لو الخدمة وقعت:** «مش قادر أوصل للخدمة دلوقتي، جرّب تاني» من غير crash.
- باقي الحاجات زي ما هي: صوت Kokoro جوه الـAPK، 4 أصوات، قاعدة الدقة، زر «الفهم غلط»، والتحديث من جوه التطبيق.

## للمطوّر

### الـSecrets المطلوبة على GitHub

| الاسم | إيه ده |
| --- | --- |
| `GEMINI_API_KEY` | مفتاح Gemini. بيتحط على الـworker كـWorker secret وقت النشر، ومش بيوصل للـAPK. |
| `CLOUDFLARE_API_TOKEN` | توكن Cloudflare عشان الـworkflow ينشر الـworker. |
| `CLOUDFLARE_ACCOUNT_ID` | رقم حساب Cloudflare بتاع محمد. |
| `SPEAKLY_KEYSTORE_B64` | مفتاح توقيع الـAPK (base64 لملف PKCS12). |
| `SPEAKLY_KEYSTORE_PASSWORD` | كلمة سر مفتاح التوقيع. |

من غير توكن Cloudflare، الـworkflow يبني الـAPK ويكمّل، بس الـworker ما يتنشرش. تقدر تنشره بنفسك من مجلد `worker` بـ`npx wrangler deploy`.

### البناء

```
gradle testDebugUnitTest assembleRelease
```

الموديل مش في المستودع. الـworkflow بينزّله من Hugging Face (نفس نسخة `bf1c240`) ويتحقق من SHA-256 قبل البناء.

### الاختبارات

```
gradle testDebugUnitTest
```

منها `SecretScanTest` اللي بيفشل لو أي مفتاح API أو توكن اتكتب في ملفات المشروع، و`BackendConfigTest` للتأكد إن التطبيق بيروح للـworker ومش لـGoogle.
