# Wiccan Sanctuary — Unity 3D world (C#)

Job: 3D world rendering, embedded into the Android app as a Unity library
in a later stage.

Stage 1 contains only C# source:

- `Assets/Scripts/SanctuaryBridge.cs` — bridge message contract with the
  Kotlin shell (see `../docs/bridge-contract.md`).
- `Assets/Scripts/WorldBootstrap.cs` — placeholder scene bootstrap
  (moonlit ground plane) for the first embedding test.

Honest limit: Unity is not installed in the build sandbox, so this code
has **not been compiled or run**. It needs proof in the Unity editor on a
computer with Unity installed before anyone calls it working.
