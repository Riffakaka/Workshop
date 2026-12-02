#!/data/data/com.termux/files/usr/bin/bash

set -euo pipefail

PROJECT="$HOME/MasterskayaKotlin"
MAIN="$PROJECT/app/src/main/java/app/treatlist/ru/MainActivity.kt"

cd "$PROJECT" || exit 1

line() {
    echo "----------------------------------------"
}

check_file() {
    if [ -f "$1" ]; then
        echo "[OK] $2"
    else
        echo "[НЕТ] $2"
    fi
}

check() {
    echo
    echo "       МАСТЕРСКАЯ — ДИАГНОСТИКА"
    line

    echo "1. СОСТОЯНИЕ GIT"
    git branch --show-current
    git log -1 --oneline
    git status --short

    line
    echo "2. ОСНОВНЫЕ ФАЙЛЫ"

    check_file "$MAIN" "MainActivity.kt"
    check_file "app/build.gradle.kts" "Настройки Gradle"
    check_file "app/src/main/AndroidManifest.xml" "AndroidManifest.xml"
    check_file ".github/workflows/android-apk.yml" "Сборка GitHub Actions"

    line
    echo "3. РЕСУРСЫ"

    check_file "app/src/main/res/drawable-nodpi/ic_launcher_custom.jpg" "Иконка приложения"
    check_file "app/src/main/res/font/press_start_2p.ttf" "Шрифт Press Start 2P"
    check_file "app/src/main/res/font/handjet.ttf" "Шрифт Handjet"

    line
    echo "4. НАСТРОЙКИ ИКОНОК"

    grep -n -E 'android:icon|android:roundIcon' \
        app/src/main/AndroidManifest.xml || true

    line
    echo "5. ПРОВЕРКА ИЗМЕНЕНИЙ"

    if git diff --check; then
        echo "[OK] Ошибок форматирования в отслеживаемых изменениях нет"
    else
        echo "[ОШИБКА] Проверь изменения Git"
    fi

    echo
    echo "Изменённые отслеживаемые файлы:"
    git diff --stat

    line
    echo "6. ПОИСК ЗАМЕТОК В КОДЕ"

    if [ -f "$MAIN" ]; then
        grep -n -E 'TODO|FIXME|XXX' "$MAIN" || echo "Таких пометок не найдено"
    fi

    line
    echo "ПРОВЕРКА ЗАВЕРШЕНА"
    echo "Изменения в исходниках не вносились."
}

backup() {
    mkdir -p backups
    DEST="backups/MainActivity-$(date +%Y%m%d-%H%M%S).kt"
    cp "$MAIN" "$DEST" || exit 1
    echo "Резервная копия создана:"
    echo "$DEST"
}

build() {
    if ! command -v gradle >/dev/null 2>&1; then
        echo "[ОШИБКА] Gradle не установлен."
        exit 1
    fi

    if [ -z "${ANDROID_HOME:-}${ANDROID_SDK_ROOT:-}" ]; then
        echo "[ОШИБКА] Не найден Android SDK."
        exit 1
    fi

    gradle --no-daemon assembleDebug
}

patch_action() {
    if [ "$#" -ne 2 ] || [ -z "${2:-}" ]; then
        echo "[ОШИБКА] Укажи путь к файлу патча."
        echo "Пример: ./workshop-helper.sh patch-check update.patch"
        return 2
    fi

    python tools/patch_manager.py "$1" "$2"
}

case "${1:-check}" in
    check)
        check
        echo
        echo "7. ПРОВЕРКА ВСЕГО ПРОЕКТА"
        python tools/project_check.py
        echo
        echo "8. ТЕСТИРОВАНИЕ АНАЛИЗАТОРА"
        python tools/test_kotlin_check.py
        echo
        echo "9. ТЕСТИРОВАНИЕ МЕНЕДЖЕРА ПАТЧЕЙ"
        python tools/test_patch_manager.py
        ;;
    backup) backup ;;
    build)  build ;;
    patch-check)   patch_action check "${@:2}" ;;
    patch-preview) patch_action preview "${@:2}" ;;
    patch-apply)   patch_action apply "${@:2}" ;;
    *)
        echo "Команды:"
        echo "./workshop-helper.sh check"
        echo "./workshop-helper.sh backup"
        echo "./workshop-helper.sh build"
        ;;
esac
