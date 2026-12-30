# Sirr Files

- ارفع كل المحتويات، ومنها مجلد .github، إلى الفرع main.
- من Actions انتظر نجاح البناء ثم نزّل sirr-debug-apk.
- مفتاح ثابت للتحديثات: أنشئه بـ keytool (alias: androiddebugkey، كلمتا السر: android) وضعه بصيغة base64 في Secret باسم DEBUG_KEYSTORE_B64.
- لا تضف أي صلاحية، وإلا ظهرت أيقونة «معلومات التطبيق» بعد الإخفاء.
