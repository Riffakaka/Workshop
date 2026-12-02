import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path("app/src/main")
ANALYZER = Path("tools/kotlin_check.py")

if not ROOT.is_dir():
    print("[ОШИБКА] Не найдена папка app/src/main")
    sys.exit(1)

errors = 0

print("\nПРОВЕРКА ВСЕГО ANDROID-ПРОЕКТА")
print("----------------------------------------")

# Проверяем все Kotlin-файлы.
kotlin_files = sorted(ROOT.rglob("*.kt"))
print(f"\nНайдено Kotlin-файлов: {len(kotlin_files)}")

for file in kotlin_files:
    result = subprocess.run(
        [sys.executable, str(ANALYZER), str(file)],
        capture_output=True,
        text=True
    )

    if result.returncode == 0:
        print(f"[OK] Kotlin: {file}")
    else:
        print(f"[ОШИБКА] Kotlin: {file}")
        print(result.stdout)
        print(result.stderr)
        errors += 1

# Проверяем XML-файлы.
xml_files = sorted(ROOT.rglob("*.xml"))
print(f"\nНайдено XML-файлов: {len(xml_files)}")

for file in xml_files:
    try:
        ET.parse(file)
        print(f"[OK] XML: {file}")
    except ET.ParseError as error:
        print(f"[ОШИБКА] XML: {file}")
        print(error)
        errors += 1

print("\n----------------------------------------")
print(f"Проверено Kotlin: {len(kotlin_files)}")
print(f"Проверено XML: {len(xml_files)}")
print(f"Ошибок: {errors}")

if errors:
    print("Проверка проекта не пройдена.")
    sys.exit(1)

print("[OK] Структурная проверка проекта пройдена.")
print("Компиляцию по-прежнему выполняет GitHub Actions.")
