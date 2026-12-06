# re3-recomp

Static recompilation of the 1999 PC Resident Evil 3 (GOG release) to native code, aiming at an
Android build for the AYN Thor with the dual-screen tracker from `re3-thor-companion` built in.

This repository contains tools and runtime code only. It never contains game code or data:
everything generated from the user's own game files goes to `gen/` and `out/`, which git
ignores.

Status and plan: [docs/feasibility.md](docs/feasibility.md).
