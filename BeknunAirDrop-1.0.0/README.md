# BeknunAirDrop 1.0.0

Plugin for Olicraft — Paper 1.21.11, Java 21, Maven.

## Build
Run:
```bash
mvn clean package
```
Output:
`target/BeknunAirDrop-1.0.0.jar`

GitHub Actions builds the plugin on every push. Download the JAR from the workflow run's **Artifacts** section.

## Install
1. Upload the JAR to the server's `plugins` folder.
2. Restart the Paper server.
3. Stand at the center point and run `/airdrop setspawn`.
4. Run `/airdrop start` for a manual test.

## Commands
- `/airdrop setspawn`
- `/airdrop start`
- `/airdrop stop`
- `/airdrop reload`
- `/airdrop status`

Permission: `beknunairdrop.admin` (default: OP).

## Behaviour
- Scheduled Friday/Saturday/Sunday, 06:00–19:00, every 30-minute time slot.
- Schedule uses the server machine's local timezone.
- Scheduled event is skipped if no player is online.
- Random landing point 30–70 blocks from the configured center.
- A falling chest block is used for the arrival animation; it becomes a real chest on landing.
- Three configurable LootGuardians waves. The visible name is red and bold: `LootGuardians`.
- The chest is protected and locked until all waves are defeated.
- Five independent reward rolls, each placed in a random free chest slot.
- PvP is not disabled or restricted by this plugin.

## Important: BoomRod integration
The 2% reward entry is currently a labelled fishing-rod placeholder. To give the actual functional Beknun BoomRod,
the item creation code or its PersistentDataContainer key from the BeknunBoomRod plugin must be integrated.
Do not treat the placeholder as the working weapon.

## Before production
Test on a backup server. Confirm your Paper build resolves the declared API dependency and run the GitHub Actions build.
Review `config.yml`, especially the wave difficulty and server timezone.
