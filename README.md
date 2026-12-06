# re3-recomp

Static recompilation of the 1999 PC Resident Evil 3 (GOG release) to native code, aiming at an
Android build for the AYN Thor with the dual-screen tracker from `re3-thor-companion` built in.

This repository contains tools and runtime code only. It never contains game code or data:
everything generated from the user's own game files goes to `gen/` and `out/`, which git
ignores.

Status and plan: [docs/feasibility.md](docs/feasibility.md).

## Putting the game on the device

Copy your GOG Resident Evil 3 folder (the one with ResidentEvil3.exe and Rofs1-15.dat) to the
device, for example to `Download/RE3`, then open the app and choose that folder. The app checks
the exe is the GOG build this APK was made from, copies the game into its own folder and builds
the tracker's maps. The copy in Download can be deleted afterwards. The Steam release is not
supported: its exe is DRM-wrapped.
