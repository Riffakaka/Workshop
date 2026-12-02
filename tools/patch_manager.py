import argparse
import shutil
import subprocess
import sys
from datetime import datetime
from pathlib import Path

ROOT = Path.cwd().resolve()
BACKUPS = ROOT / "backups"


def run_git(*args):
    return subprocess.run(
        ["git", *args],
        cwd=ROOT,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace"
    )


def get_files(patch):
    result = run_git("apply", "--numstat", str(patch))

    if result.returncode != 0:
        raise ValueError(result.stderr.strip() or "Git не смог прочитать патч.")

    summary = run_git("apply", "--summary", str(patch))
    if summary.returncode != 0:
        raise ValueError("Не удалось проверить структуру патча.")

    summary_text = summary.stdout.lower()
    if "rename" in summary_text or "copy" in summary_text:
        raise ValueError("Переименование и копирование файлов пока не поддерживаются.")
    if "mode change" in summary_text:
        raise ValueError("Изменение прав доступа файлов не поддерживается.")

    files = []

    for line in result.stdout.splitlines():
        parts = line.split("\t", 2)
        if len(parts) != 3:
            raise ValueError("Не удалось разобрать список файлов патча.")

        added, deleted, name = parts

        if added == "-" or deleted == "-":
            raise ValueError(f"Бинарные файлы не поддерживаются: {name}")

        if not name or name.startswith('"') or any(c in name for c in "\t\r\n"):
            raise ValueError("Путь файла имеет неподдерживаемый формат.")

        if name not in files:
            files.append(name)

    if not files:
        raise ValueError("Патч не содержит поддерживаемых текстовых изменений.")

    return files


def validate_path(name):
    path = Path(name)

    if path.is_absolute() or ".." in path.parts or "\\" in name:
        raise ValueError(f"Недопустимый путь в патче: {name}")

    current = ROOT

    for part in path.parts:
        current = current / part

        if current.is_symlink():
            raise ValueError(f"Путь содержит символическую ссылку: {name}")

    target = ROOT / path

    if not target.resolve().is_relative_to(ROOT):
        raise ValueError(f"Путь выходит за пределы проекта: {name}")

    if target.exists() and not target.is_file():
        raise ValueError(f"Целевой путь не является обычным файлом: {name}")

    return target


def main():
    parser = argparse.ArgumentParser(
        description="Безопасное применение Git-патчей"
    )
    parser.add_argument("action", choices=["check", "preview", "apply"])
    parser.add_argument("patch", help="Путь к .patch или .diff файлу")
    args = parser.parse_args()

    patch = Path(args.patch).resolve()

    if not patch.is_file():
        print("[ОШИБКА] Файл патча не найден.")
        return 1

    try:
        patch.read_text(encoding="utf-8")
        files = get_files(patch)
        targets = {name: validate_path(name) for name in files}
    except (ValueError, UnicodeDecodeError, OSError) as error:
        print(f"[ОШИБКА] {error}")
        return 1

    result = run_git("apply", "--check", str(patch))

    if result.returncode != 0:
        print("[ОШИБКА] Патч не прошёл предварительную проверку.")
        print(result.stderr)
        return 1

    print("[OK] Патч прошёл предварительную проверку.")
    print("\nФайлы, которые затронет патч:")

    for name in files:
        print(f"  - {name}")

    if args.action == "check":
        print("\nИзменения не применялись.")
        return 0

    if args.action == "preview":
        print("\nСОДЕРЖИМОЕ ПАТЧА")
        print("----------------------------------------")
        print(patch.read_text(encoding="utf-8"))
        print("\nИзменения не применялись.")
        return 0

    print("\nПеред применением будут сохранены резервные копии.")
    answer = input("Для подтверждения введи APPLY: ").strip()

    if answer != "APPLY":
        print("[ОТМЕНА] Патч не применён.")
        return 0

    existing = {
        name: target
        for name, target in targets.items()
        if target.is_file()
    }

    backup_dir = None
    saved = 0

    if existing:
        backup_dir = BACKUPS / (
            "patch-" + datetime.now().strftime("%Y%m%d-%H%M%S")
        )

        try:
            for name, source in existing.items():
                destination = backup_dir / name
                destination.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(source, destination)
                saved += 1
        except OSError as error:
            print(f"[ОШИБКА] Не удалось создать резервную копию: {error}")
            return 1

    result = run_git("apply", str(patch))

    if result.returncode != 0:
        print("[ОШИБКА] Применение не удалось.")
        print(result.stderr)
        if backup_dir:
            print(f"Резервные копии: {backup_dir}")
        return 1

    print("[OK] Патч применён.")
    print(f"Создано резервных копий: {saved}")

    if backup_dir:
        print(f"Папка: {backup_dir}")

    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, subprocess.SubprocessError) as error:
        print(f"[ОШИБКА] {error}")
        sys.exit(1)
