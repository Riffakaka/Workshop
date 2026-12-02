import subprocess
import tempfile
from pathlib import Path

analyzer = Path("tools/kotlin_check.py")

tests = [
    ("Корректный код",
     'package demo\nfun main() { println("OK") }\n', 0),

    ("Незакрытая скобка",
     "package demo\nfun main() {\n", 1),

    ("Незакрытая строка",
     'package demo\nval text = "hello\n', 1),

    ("Лишняя скобка",
     "package demo\nfun main() { } }\n", 1),
]

failed = 0

for name, source, expected in tests:
    with tempfile.NamedTemporaryFile(
        mode="w", suffix=".kt", encoding="utf-8", delete=False
    ) as file:
        file.write(source)
        filename = file.name

    try:
        result = subprocess.run(
            ["python", str(analyzer), filename],
            capture_output=True,
            text=True
        )

        passed = result.returncode == expected

        print(
            ("[OK] " if passed else "[ОШИБКА] ") + name
        )

        if not passed:
            print(result.stdout)
            print(result.stderr)
            failed += 1
    finally:
        Path(filename).unlink(missing_ok=True)

print("----------------------------------------")
print(f"Успешно: {len(tests) - failed}/{len(tests)}")

if failed:
    raise SystemExit(1)

print("Все тесты пройдены.")
