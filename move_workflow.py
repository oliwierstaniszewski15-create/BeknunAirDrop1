
from pathlib import Path
import shutil

try:
    root = Path(".")

    source = root / "BeknunAirDrop-1.0.0" / ".github" / "workflows"
    target = root / ".github" / "workflows"

    if not source.is_dir():
        raise FileNotFoundError("Nie znaleziono .github/workflows!")

    target.mkdir(parents=True, exist_ok=True)

    for item in source.iterdir():
        destination = target / item.name

        if destination.exists():
            if destination.is_dir():
                shutil.rmtree(destination)
            else:
                destination.unlink()

        shutil.move(str(item), str(destination))
        print(f"✅ Moved: {item.name}")

    print("✅ .github/workflows moved to repository root")
    print("✅ SUCCESS! PROJECT READY")

except Exception as error:
    print(f"❌ ERROR: {error}")
