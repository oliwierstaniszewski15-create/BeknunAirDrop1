
from pathlib import Path
import shutil

try:
    root = Path(".")
    source = root / "BeknunAirDrop-1.0.0" / "pom.xml"
    target = root / "pom.xml"

    if not source.exists():
        raise FileNotFoundError("Nie znaleziono pom.xml!")

    if target.exists():
        target.unlink()

    shutil.move(str(source), str(target))

    print("✅ pom.xml moved to repository root")
    print("✅ SUCCESS! PROJECT READY")

except Exception as error:
    print(f"❌ ERROR: {error}")
