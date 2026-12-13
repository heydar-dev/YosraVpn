# YosraVpn (build repository)

This repository transports the YosraVpn Android source as split zip parts
under `source-parts/` and builds it with GitHub Actions
(`.github/workflows/build.yml`): the workflow reassembles the parts,
verifies the sha256, extracts the source, runs unit tests and builds
debug + unsigned release APKs as artifacts. Final signing is done locally;
no signing keys are stored in this repository.

YosraVpn is licensed under the Apache License, Version 2.0 and is maintained
collectively by The YosraVpn Contributors. See the LICENSE and NOTICE files
inside the source archive. Bundled third-party components and their licenses
are listed in THIRD_PARTY_NOTICES.md inside that archive.
