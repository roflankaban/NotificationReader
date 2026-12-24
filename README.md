# NotificationReader (Озвучення сповіщень)

Android-додаток на **Kotlin + Jetpack Compose**, який автоматично зачитує вголос вхідні сповіщення від вибраних додатків **лише коли підключено навушники**, без дублювання, з автовизначенням **української (`uk-UA`), англійської (`en-US`) та фінської (`fi-FI`)** мов.

---

## Можливості

- **Вибір додатків:** список усіх встановлених додатків з іконками, пошуком за назвою або назвою пакету, фільтрами «Обрані» і «Системні». Вибрані додатки закріплено вгорі, стан зберігається в `DataStore`.
- **Читання відправника й тексту:** підтримує `MessagingStyle` (Telegram, WhatsApp, Viber, Signal, Messenger тощо) і звичайні / `BigText` / inbox сповіщення. Автоматично прибирає повторний префікс `Ім'я: `, зайві URL-посилання (залишає лише домен для самого лінку), невидимі символи та скорочує надто довгі тексти (>350 символів).
- **Захист від дублювання (`MessageDeduplicator`):**
  - кеш історії повідомлень `MessagingStyle` за `(додаток, відправник, текст, timestamp)`;
  - контроль незмінених активних сповіщень за `notificationKey` (скидається після змахування);
  - 30-секундне вікно блокування однакового контенту між різними ключами та таймстемпами;
  - ігнорування вже активних сповіщень при підключенні служби та позначення повідомлень вибраних додатків як прочитаних навіть без навушників, щоб старі репліки не озвучувались пачкою пізніше.
- **Робота лише в навушниках:** перевірка дротових, USB, Bluetooth A2DP/SCO, BLE Audio і слухових апаратів перед кожною фразою. При відключенні навушників (`AudioDeviceCallback` + `ACTION_AUDIO_BECOMING_NOISY`) озвучення миттєво зупиняється, а черга очищається.
- **Автовизначення мови (УКР / ENG / FIN):** офлайн **ML Kit Language ID** + словникова й діакритична евристика для кирилиці, фінської (`ä`, `ö`, `å` і коротких фраз без діакритики) та англійської. Послідовна черга TTS чисто перемикає мову для кожного фрагмента (навіть якщо відправник і текст різними мовами).
- **Контроль голосів і швидкості:** кнопки перевірки голосу для кожної мови, швидкий перехід до завантаження відсутніх пакетів TTS та повзунок швидкості мовлення (`0.75x–1.5x`).

---

## Встановлення на телефон

1. Завантажте `NotificationReader-debug.apk` зі сторінки [Releases](https://github.com/roflankaban/NotificationReader/releases/tag/v1.0.0) (або з артефактів GitHub Actions).
2. Встановіть APK на пристрій (Android 8.0 / API 26+).
3. Відкрийте **«Озвучення сповіщень»** і натисніть **«Відкрити налаштування»**, щоб надати **Доступ до сповіщень**.
   - **Android 13+:** якщо перемикач неактивний, натисніть **«Про додаток»** → меню **⋮** (вгорі праворуч) → **«Дозволити обмежені налаштування»**, після чого знову відкрийте доступ до сповіщень.
4. Позначте потрібні додатки у списку.
5. Перевірте індикатори **УКР / ENG / FIN** — якщо біля якоїсь мови стоїть `!`, натисніть **«Завантажити голоси TTS»** і довстановіть пакет мовлення (наприклад, у «Мовленнєвих сервісах Google»).
6. Підключіть навушники та натисніть **УКР / ENG / FIN**, щоб перевірити звучання.

---

## Локальна збірка

Потрібні **JDK 17** та **Android SDK** (`compileSdk 36`, `minSdk 26`, `targetSdk 35`):

```bash
./gradlew testDebugUnitTest assembleDebug
```

Готовий APK буде створено в `app/build/outputs/apk/debug/app-debug.apk`.

---

## English Overview

**NotificationReader** is a native Android app (Kotlin + Jetpack Compose) that reads aloud incoming messages from user-selected apps **only when headphones are connected**, prevents duplicate announcements across `MessagingStyle` updates and reposts, and automatically switches offline TTS between **Ukrainian (`uk-UA`), English (`en-US`), and Finnish (`fi-FI`)** using Google ML Kit Language ID and fallback heuristics.

Download the latest APK from [Releases](https://github.com/roflankaban/NotificationReader/releases/tag/v1.0.0) or build locally with `./gradlew testDebugUnitTest assembleDebug`.

---

## Ліцензія

[MIT](LICENSE)
