package com.speakly.app.domain

enum class GeminiErrorKind {
    MISSING_KEY,
    INVALID_KEY,
    QUOTA,
    MODEL_NOT_FOUND,
    NETWORK,
    SERVER,
    BAD_RESPONSE,
    SAFETY,
    UNKNOWN
}

/** Calm Arabic messages. The learner never has to debug anything alone. */
object ErrorMessages {
    const val NO_INTERNET = "مفيش إنترنت دلوقتي. اتأكد من الاتصال وجرّب تاني."
    const val KEY_MISSING = "محتاج مفتاح Gemini المجاني الأول. افتح الإعدادات وهتلاقي الخطوات بسيطة."
    const val KEY_INVALID = "مفتاح Gemini اللي في الإعدادات مش صحيح. راجع المفتاح في الإعدادات وجرّب تاني."
    const val QUOTA = "خلصت الحصة المجانية بتاعة Gemini مؤقتًا. استنى شوية وجرّب تاني، أو جرّب بكرة."
    const val SERVER = "خدمة Gemini مشغولة دلوقتي. جرّب تاني بعد لحظة."
    const val BAD_RESPONSE = "مش قادر أفهم رد Gemini دلوقتي. جرّب تاني."
    const val SAFETY = "مش قادر أرد على الكلام ده. جرّب موضوع تاني."
    const val UNKNOWN = "حصلت مشكلة صغيرة. جرّب تاني."
    const val MODEL_NOT_FOUND = "موديل Gemini مش متاح للمفتاح ده. جرّب تاني أو راجع المفتاح في الإعدادات."

    const val MIC_UNAVAILABLE = "خدمة التعرف على الكلام مش متاحة على الجهاز ده. تقدر تكتب بالإنجليزي تحت."
    const val MIC_PERMISSION = "محتاج إذن الميكروفون عشان أسمعك. اضغط الزرار ووافق على الإذن."
    const val MIC_NO_MATCH = "ما سمعتش كلام واضح. اضغط وتكلم تاني بصوت أوضح."
    const val MIC_NETWORK = "التعرف على الكلام محتاج إنترنت دلوقتي. اتأكد من الاتصال وجرّب تاني."
    const val MIC_BUSY = "لحظة واحدة… جرّب تاني."
    const val MIC_AUDIO = "في مشكلة في الميكروفون. اقفل التطبيقات اللي بتستخدمه وجرّب تاني."
    const val MIC_LANGUAGE = "التعرف على الإنجليزي مش متاح على الجهاز ده. جرّب تغيّر اللهجة من الإعدادات."
    const val MIC_GENERIC = "مش قادر أسمعك دلوقتي. جرّب تاني."
    const val TTS_UNAVAILABLE = "الصوت مش متاح على الجهاز ده، فهكتبلك الرد بدل ما أتكلم."

    fun messageFor(kind: GeminiErrorKind): String = when (kind) {
        GeminiErrorKind.MISSING_KEY -> KEY_MISSING
        GeminiErrorKind.INVALID_KEY -> KEY_INVALID
        GeminiErrorKind.QUOTA -> QUOTA
        GeminiErrorKind.MODEL_NOT_FOUND -> MODEL_NOT_FOUND
        GeminiErrorKind.NETWORK -> NO_INTERNET
        GeminiErrorKind.SERVER -> SERVER
        GeminiErrorKind.BAD_RESPONSE -> BAD_RESPONSE
        GeminiErrorKind.SAFETY -> SAFETY
        GeminiErrorKind.UNKNOWN -> UNKNOWN
    }
}
