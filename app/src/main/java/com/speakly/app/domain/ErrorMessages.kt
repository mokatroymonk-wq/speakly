package com.speakly.app.domain

enum class GeminiErrorKind {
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
    const val NO_INTERNET = "مشكلة نت: مش قادر أوصل للخدمة. اتأكد من الإنترنت وجرّب تاني."
    const val KEY_INVALID = "الخدمة رفضت الطلب دلوقتي، جرّب تاني بعد شوية."
    const val QUOTA = "الرصيد المجاني للخدمة خلص دلوقتي. جرّب تاني بعد شوية، أو استنى لبكرة."
    const val SERVER = "الخدمة مزنوقة دلوقتي من كتر الطلبات. جرّب تاني بعد لحظة."
    const val BAD_RESPONSE = "رد الخدمة وصل ناقص. جرّب تاني، ومحادثتك متسجلة زي ما هي."
    const val SAFETY = "مش قادر أرد على الكلام ده. جرّب موضوع تاني."
    const val UNKNOWN = "حصلت مشكلة صغيرة. جرّب تاني."
    const val MODEL_NOT_FOUND = "الخدمة مش متاحة دلوقتي. جرّب تاني."

    const val MIC_UNAVAILABLE = "خدمة التعرف على الكلام مش متاحة على الجهاز ده. تقدر تكتب بالإنجليزي تحت."
    const val MIC_PERMISSION = "محتاج إذن الميكروفون عشان أسمعك. اضغط الزرار ووافق على الإذن."
    const val MIC_NO_MATCH = "ما سمعتش كلام واضح. اضغط وتكلم تاني بصوت أوضح."
    const val MIC_NETWORK = "التعرف على الكلام محتاج إنترنت دلوقتي. اتأكد من الاتصال وجرّب تاني."
    const val MIC_BUSY = "لحظة واحدة… جرّب تاني."
    const val MIC_AUDIO = "في مشكلة في الميكروفون. اقفل التطبيقات اللي بتستخدمه وجرّب تاني."
    const val MIC_LANGUAGE = "التعرف على الإنجليزي مش متاح على الجهاز ده. جرّب تغيّر اللهجة من الإعدادات."
    const val MIC_GENERIC = "مش قادر أسمعك دلوقتي. جرّب تاني."
    const val TTS_UNAVAILABLE = "الصوت مش متاح على الجهاز ده، فهكتبلك الرد بدل ما أتكلم."

    // Speech recognition confidence (accuracy first: never correct unclear speech).
    const val SPEECH_UNCLEAR = "ممكن تعيدها؟ ما سمعتش الجملة بوضوح كفاية، فمش هصححها."
    const val CONFIRM_SPEECH_HINT = "اتأكد إن ده كلامك قبل ما أرد."
    const val REPEAT_PROMPT = "تمام، اضغط المايك وقولها تاني براحتك."

    // The app voice needs a moment or is not supported on this device.
    const val KOKORO_PREPARING = "بنجهّز الصوت… هستخدم صوت أندرويد مؤقتًا لحد ما يخلص."
    const val KOKORO_UNSUPPORTED = "جهازك مش بيدعم الصوت ده، فهستخدم صوت أندرويد."
    const val KOKORO_FAILED = "الصوت مشتغلش، فهكمل بصوت أندرويد."

    fun messageFor(kind: GeminiErrorKind): String = when (kind) {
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
