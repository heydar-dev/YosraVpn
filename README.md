# YosraVpn (build repository)

This repository transports the YosraVpn Android source as split zip parts
under `source-parts/` and builds it with GitHub Actions
(`.github/workflows/build.yml`): the workflow reassembles the parts,
verifies the sha256, extracts the source, runs unit tests and builds
debug + unsigned release APKs as artifacts. Final signing is done locally;
no signing keys are stored in this repository.

YosraVpn is a modified version licensed under AGPL-3.0; see the LICENSE and
notice files inside the source archive.
