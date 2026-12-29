# ♛ Brilliant Chess

Шахматы для Android, где **любой твой ход — Brilliant**, а **любой ход бота — Blunder**.
Ты играешь за **Witty Alien** (белые) против **Магнуса Карлсена** (чёрные, бот «Stockfish Lv1»):
большая доска по центру экрана, имена игроков над и под доской. Бот максимально поддаётся:
отдаёт фигуры, не берёт твои, не ставит мат и сам ослабляет прикрытие короля — так что проходит
даже «детский мат» в 3–5 ходов.

Есть переключатель **«Дебют Чингисхана»**: если он включён, после первого хода игрока все пешки
соперника превращаются в ладьи и играет звук `genghis.ogg` (00:04–00:06.5 выбранного mp3, 2,5 с).

APK собирается автоматически на GitHub Actions и лежит в разделе **Releases** (тег `latest`):

> **Скачать APK:** https://github.com/ladivsoyt230-gif/brilliant-chess/releases/download/latest/BrilliantChess.apk

## Что внутри

| Событие | Что происходит |
|---|---|
| Начало партии (запуск и «Новая партия») | звук `start.ogg` — первые **0:00–0:05** присланного mp3 |
| Любой ход игрока | над фигурой слева вверху появляется иконка **Brilliant** + звук `move.ogg` — **первые 2.0 с** нового присланного mp3 (0:00–0:02.0) |
| Любой ход бота | над фигурой слева вверху появляется иконка **Blunder** |
| «Дебют Чингисхана» включён | после первого хода игрока все пешки Магнуса становятся ладьями + звук `genghis.ogg` — **00:04–00:06.5** (2,5 с) выбранного mp3 |
| Мат, который поставил игрок | звук `mate.ogg` — **1:46–1:51** mp3, затем полноэкранное видео |
| Конец видео | через root тихо ставится `bootanimation.zip` (это же видео, без звука), затем приложение закрывается — без лога и без перезагрузки |

**Звуки не обрывают друг друга.** Все эффекты (`start.ogg`, `move.ogg`, `genghis.ogg`, `mate.ogg`) проигрываются
очередью: новый ход не останавливает текущий звук — он доигрывает до конца, затем запускается
следующий из очереди. Если игрок поставил мат, пока звучит предыдущий ход, звук мата (1:46–1:51)
начнётся после него, а видео откроется только после окончания звука мата.

Иконки взяты по ссылкам из задания:

* Brilliant — `https://static.wikia.nocookie.net/chess-icons/images/f/fa/Brilliant_move_icon.png/...`
* Blunder — `https://static.wikia.nocookie.net/chess-icons/images/1/17/Blunder_icon.png/...`

## Бот

`Bot.java` — «Stockfish уровня 1» с принудительным поддавком. Для каждого легального хода бот
делает двухслойный просчёт (свой ход + лучший ответ игрока), оценивает позицию с точки зрения
игрока и выбирает **худший для себя** ход. Дополнительно:

* не берёт фигуры игрока (штраф за взятие);
* не ставит мат и не делает пат (огромный штраф);
* специально двигает пешки прикрытия короля `f7/g7/h7/e7` — открывает диагонали для быстрой атаки;
* если у игрока есть мат в 1 — в 95% случаев даёт его поставить;
* 72% — самый плохой ход, остальное — 2–4-й по плохости (чтобы партии отличались).

## Установка

1. Скачай `BrilliantChess.apk` (ссылка выше или артефакт сборки в Actions).
2. Открой файл на телефоне и разреши установку из неизвестных источников.
3. Запусти **Brilliant Chess**: белые — ты, чёрные — бот.

## Видео → bootanimation.zip

Приложение не запускает `ffmpeg` на телефоне: `bootanimation.zip` готовится заранее
(`tools/make_bootanim.py`) из `app/assets/video.mp4`:

* кадры 1080×2400 (портрет), видео вписывается по ширине и центрируется, поля чёрные;
* 24 кадра/с, JPEG; `desc.txt`: `1080 2400 24` + `p 0 0 part0` (зациклено до конца загрузки);
* звука в zip нет — bootanimation его и не проигрывает.

Когда видео в приложении заканчивается, `BootAnimInstaller` копирует zip в приватную папку и
выполняет от root (`su -c sh install_bootanim.sh`):

1. **Magisk / KernelSU / APatch**: создаётся модуль `/data/adb/modules/brilliant_bootanim/`
   с `system/media/bootanimation.zip` (и копиями в `system/product/media`, `system/system_ext/media`,
   если эти папки есть на устройстве). Модуль подменяет анимацию через magic mount и переживает
   динамические разделы Android 12+.
2. Дополнительно — прямая замена `/system/media/bootanimation.zip`, `/product/media/...` и т.д.
   с попыткой `mount -o rw,remount` (для других видов root).
3. Копия в `/data/local/bootanimation.zip` (старый путь, на новых Android не используется).
4. Оригинальные файлы сохраняются в `/data/local/brilliant_bootanim_backup/`.

После установки приложение просто закрывается: перезагрузки нет, лог на экране не показывается.
Если root нет — установка тихо не сработает, приложение всё равно закроется.

> ⚠️ Замена bootanimation меняет системный файл. Если что-то пойдёт не так, верни оригинал из
> `/data/local/brilliant_bootanim_backup/` или удали модуль `brilliant_bootanim` (Magisk:
> «Удалить» в списке модулей; либо `rm -rf /data/adb/modules/brilliant_bootanim` + перезагрузка).

## Структура проекта

```
app/
  AndroidManifest.xml
  assets/
    icons/brilliant.png, blunder.png   # иконки Brilliant / Blunder
    sounds/start.ogg, move.ogg, genghis.ogg, mate.ogg
    video.mp4                          # видео для экрана и для bootanimation
  res/mipmap-xxxhdpi/ic_launcher.png
  src/com/brilliantchess/app/
    Chess.java            # правила шахмат (ходы, рокировка, взятие на проходе, превращение, SAN)
    Bot.java              # бот «Stockfish Lv1» с поддавком
    BoardView.java        # доска, фигуры, подсветка, иконки Brilliant/Blunder
    MainActivity.java     # игра (Witty Alien vs Магнус Карлсен), звуки, Дебют Чингисхана, запуск видео после мата
    VideoActivity.java    # полноэкранное видео и запуск установки bootanimation
    BootAnimInstaller.java# root-установка bootanimation.zip (без перезагрузки)
tools/
  build.sh                # сборка APK без Gradle: aapt2 → javac → d8 → zipalign → apksigner
  make_bootanim.py        # видео → bootanimation.zip (ffmpeg + python)
  SelfTest.java           # perft-тест движка и 60 тестовых партий против бота
.github/workflows/build.yml  # GitHub Actions: сборка APK и публикация в Releases
keystore/debug.keystore   # отладочный ключ подписи (пароль android)
```

## Сборка

### На GitHub (основной способ)

Каждый push в `main` или ручной запуск workflow **Build APK**:

1. ставит JDK 17 и ffmpeg;
2. `tools/build.sh` скачивает platform android-36 и build-tools 36.0.0 в `.sdk/` (если их нет),
   собирает `bootanimation.zip` из видео, компилирует и подписывает APK;
3. загружает `BrilliantChess.apk` в артефакты и обновляет релиз `latest`.

### Локально (Linux)

```bash
# нужны: JDK 17, python3, ffmpeg, curl, unzip
bash tools/build.sh          # APK появится в dist/BrilliantChess.apk
```

На aarch64 (как на самом телефоне) можно передать свои `AAPT2`, `ZIPALIGN`, `ANDROID_JAR`,
`D8_JAR`, `APKSIGNER_JAR`, `JAVA`, `JAVAC`, `KEYTOOL` — так APK собирается даже без x86-ПК
(например, `aapt2`/`zipalign` через `qemu-x86_64-static`).

### Самотест движка и бота

```bash
javac -source 8 -target 8 -cp $ANDROID_JAR -d out $(find app/src -name '*.java') tools/SelfTest.java
java -cp out com.brilliantchess.app.SelfTest
# perft(1..4) = 20 / 400 / 8902 / 197281
# 60 партий: бот проигрывает матом ~57 раз, самый быстрый мат — на 3-м ходу
```

## Отличия от Stockfish

Настоящий Stockfish уровня 1 не поддаётся специально: он может поставить мат или забрать фигуру.
Здесь движок написан на Java и стилизован под «Stockfish Lv1», но его цель — проиграть как можно
быстрее, поэтому он всегда выбирает плохой ход. Именно это и нужно, чтобы прошёл «детский мат»
и сработал сценарий с матом игрока → видео → bootanimation.

## Лицензия

MIT
