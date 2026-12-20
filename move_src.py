
from pathlib import Path
import shutil

try:
    root = Path(".")
    source = root / "BeknunAirDrop-1.0.0" / "src"
    target = root / "src"

    if not source.is_dir():
        raise FileNotFoundError("Nie znaleziono folderu src!")

    if target.exists():
        shutil.rmtree(target)

    shutil.move(str(source), str(target))

    print("✅ src/ moved to repository root")
    print("✅ SUCCESS! PROJECT READY")

except Exception as error:
    print(f"❌ ERROR: {error}")
