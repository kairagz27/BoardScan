# Stockfish 19 в BoardScan

BoardScan запускает Stockfish отдельным процессом и передаёт команды по протоколу UCI. APK включает исполняемые файлы для Android API 29+ (`arm64-v8a` и `x86_64`) и одну общую нейронную сеть NNUE. После установки анализ работает офлайн.

[Неизменённый исходный код Stockfish 19](https://github.com/official-stockfish/Stockfish/tree/edb0d9db6731067ec50ce619ff372b463bc4dd5d) распространяется на условиях [GNU GPL версии 3 или новее](https://github.com/official-stockfish/Stockfish/blob/edb0d9db6731067ec50ce619ff372b463bc4dd5d/Copying.txt). Текст лицензии и сведения об авторах включены в `assets/stockfish` внутри APK.

Для пересборки исполняемых файлов установите Android NDK r27c и выполните команды в PowerShell 7.

```powershell
git clone --branch sf_19 --depth 1 https://github.com/official-stockfish/Stockfish.git
./stockfish/build-android.ps1 -NdkPath <путь-к-NDK-r27c> -SourcePath ./Stockfish
```

Скрипт собирает Android PIE с минимальным уровнем API 29 и выравниванием сегментов ELF на 16 КиБ. Динамическими зависимостями остаются системные библиотеки Android. Весовая сеть упакована один раз для обеих архитектур с помощью `NNUE_EMBEDDING_OFF`.

Gradle загружает [официальную сеть nn-1a298aa575a0.nnue](https://tests.stockfishchess.org/api/nn/nn-1a298aa575a0.nnue) и проверяет SHA-256 `1a298aa575a085434d29027978dc36867fe9c5bcea9376654b7a8eba1e52dfc2`. Для первой сборки с `--offline` заранее поместите файл в `.gradle/stockfish-assets/stockfish/`. Хеш проверяется перед упаковкой, а `gradlew clean` сохраняет проверенный файл.
