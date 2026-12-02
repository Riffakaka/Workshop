import re
import sys
from pathlib import Path

path = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(
    "app/src/main/java/app/treatlist/ru/MainActivity.kt"
)

if not path.is_file():
    print(f"[ОШИБКА] Файл не найден: {path}")
    sys.exit(1)

source = path.read_text(encoding="utf-8")
errors = []
warnings = []

# Убираем комментарии и содержимое строк, сохраняя номера строк.
def mask_source(text):
    result = list(text)
    i = 0
    state = "code"
    block_depth = 0

    def blank(pos):
        if result[pos] != "\n":
            result[pos] = " "

    while i < len(text):
        if state == "code":
            if text.startswith("//", i):
                state = "line"
                blank(i)
                blank(i + 1)
                i += 2
                continue
            if text.startswith("/*", i):
                state = "block"
                block_depth = 1
                blank(i)
                blank(i + 1)
                i += 2
                continue
            if text.startswith('"""', i):
                state = "raw"
                for j in range(3):
                    blank(i + j)
                i += 3
                continue
            if text[i] == '"':
                state = "string"
                blank(i)
                i += 1
                continue
            if text[i] == "'":
                state = "char"
                blank(i)
                i += 1
                continue

        elif state == "line":
            if text[i] == "\n":
                state = "code"
            else:
                blank(i)

        elif state == "block":
            if text.startswith("/*", i):
                block_depth += 1
                blank(i)
                blank(i + 1)
                i += 2
                continue
            if text.startswith("*/", i):
                block_depth -= 1
                blank(i)
                blank(i + 1)
                i += 2
                if block_depth == 0:
                    state = "code"
                continue
            blank(i)

        elif state == "raw":
            if text.startswith('"""', i):
                for j in range(3):
                    blank(i + j)
                i += 3
                state = "code"
                continue
            blank(i)

        elif state in ("string", "char"):
            if text[i] == "\\" and i + 1 < len(text):
                blank(i)
                blank(i + 1)
                i += 2
                continue
            if (state == "string" and text[i] == '"') or (
                state == "char" and text[i] == "'"
            ):
                blank(i)
                state = "code"
                i += 1
                continue
            blank(i)

        i += 1

    if state in ("string", "char", "raw", "block"):
        errors.append(f"Незавершённая конструкция: {state}")

    return "".join(result)


code = mask_source(source)

# Проверка скобок.
pairs = {")": "(", "}": "{", "]": "["}
stack = []
line = 1

for char in code:
    if char == "\n":
        line += 1
    elif char in "([{":
        stack.append((char, line))
    elif char in ")]}":
        if not stack:
            errors.append(f"Лишняя закрывающая скобка {char}, строка {line}")
        elif stack[-1][0] != pairs[char]:
            errors.append(f"Несовпадение скобок {char}, строка {line}")
        else:
            stack.pop()

for char, number in stack:
    errors.append(f"Не закрыта скобка {char}, строка {number}")

# Проверка package.
if not re.search(r"(?m)^\s*package\s+[\w.]+", code):
    errors.append("Не найдено объявление package")

# Проверка повторяющихся импортов.
imports = re.findall(r"(?m)^\s*import\s+([\w.*]+)", code)
seen = set()

for item in imports:
    if item in seen:
        warnings.append(f"Повторяющийся импорт: {item}")
    seen.add(item)

print(f"\nKotlin-анализатор: {path}")
print("----------------------------------------")
print(f"Строк в файле: {len(source.splitlines())}")
print(f"Импортов: {len(imports)}")

for warning in warnings:
    print("[ПРЕДУПРЕЖДЕНИЕ]", warning)

for error in errors:
    print("[ОШИБКА]", error)

if errors:
    print("\nПроверка не пройдена.")
    sys.exit(1)

print("\n[OK] Структурная проверка пройдена.")
print("Важно: это не заменяет компиляцию Kotlin.")
