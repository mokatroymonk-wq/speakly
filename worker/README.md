# speakly-api

وسيط صغير بين تطبيق Speakly وGemini. المفتاح بيقعد هنا كـsecret ومش بينزل في الـAPK.

- العنوان: https://speakly-api.mokatroymonk.workers.dev
- الطلبات: `POST /` مع هيدر `x-speakly-token`.
- الموديلات بالترتيب (الأسرع الأول): `gemini-3.5-flash-lite` ثم `gemini-3.8-flash` ثم `gemini-3.6-flash`.
- التفكير مقفول: الـworker بيحط `thinkingConfig: {"thinkingBudget": 0}` و`maxOutputTokens: 1024` جوه الطلب. لو موديل رفض الإعداد ده بـ400، بيعديه لنفس الموديل من غير الإعداد.
- كل محاولة ليها 8 ثواني كحد أقصى، والطلب كله 20 ثانية. أي 404 أو 429 أو 5xx أو تعليق → الموديل اللي بعده فورًا.
- حد بسيط: 30 طلب في الدقيقة لكل IP (في ذاكرة الـworker، تقريبي).

## النشر اليدوي

```bash
cd worker
npx wrangler deploy
npx wrangler secret put GEMINI_API_KEY   # الصق المفتاح
```

## النشر من GitHub Actions

الـworkflow بينشر الـworker لو الـsecrets دي موجودة في المستودع:

- `CLOUDFLARE_API_TOKEN`
- `CLOUDFLARE_ACCOUNT_ID`
- `GEMINI_API_KEY` (بيتحط كـWorker secret)

من غيرها الـworkflow يبني الـAPK ويكمّل عادي، بس الـworker ما يتنشرش.
