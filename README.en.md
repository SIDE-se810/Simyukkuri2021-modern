SimYukkuri 2021 (Simyukkuri2021-modern)
===

A Yukkuri Simulator

This repository is a fork of [sin-orb/Simyukkuri2021](https://github.com/sin-orb/Simyukkuri2021), focused on modernizing the build system and the launcher. The original game was developed by Mimisuke.

* https://ja.osdn.net/projects/simyukkuri/

Changes in this fork (notice of changes under Apache License 2.0, Section 4(b))
---

* Build migrated from raw javac (JDK 8) to **Gradle with a JDK 21 toolchain**; dependencies (Jackson) are fetched from Maven Central instead of hand-placed jars in `lib/`
* Jackson updated from 2.9.9 to **2.18.13** (save-data compatibility verified by a golden test)
* The 17 launcher bat/sh scripts were replaced by a single `simyukkuri.ini` config file plus a bootstrap launcher; heap size and thread count are now configurable
* Fixed the initial window position hiding behind the taskbar (now based on the `getMaximumWindowBounds()` origin)
* Fixed order-dependent tests so the whole suite passes when run in any order
* CI migrated to JDK 21 + Gradle

See [docs/performance-config.md](docs/performance-config.md) for the config file details.

System Requirements
---

* Build: JDK 21 (the Gradle toolchain can provision it automatically, so a manual install may not be needed)
* Run: JRE 21 or later
* The JDK/JRE is mandatory

How To
---
1. Clone this repository.
2. Run `./gradlew build` (`gradlew.bat build` on Windows); the jar is created as `build/libs/Simyukkuri2021-modern.jar`.
3. Run it with `java -jar build/libs/Simyukkuri2021-modern.jar`. You can tune heap and thread settings in `simyukkuri.ini` next to the jar (optional; defaults are used when absent).
* Alternatively, you can download the zip file from the binaries folder where the previous releases are located, unzip it, and run it according to the ReadMe.en.txt file in the unzipped folder (instructions for the older versions).

Contributing To The Project
---

Please read the [CONTRIBUTING](CONTRIBUTING.md) file.

License
---

Simyukkuri is licensed under the [Apache License, Version 2.0](https://www.apache.org/licenses/LICENSE-2.0).

Please read the [LICENSE](LICENSE) file, and [NOTICE.md](NOTICE.md) for attribution.

Changelog before Git was adopted
---

Please read the [CHANGELOG.txt](CHANGELOG.txt) file.
