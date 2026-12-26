<!-- Checklist: https://github.com/micronaut-projects/micronaut-core/wiki/New-Module-Checklist -->

# Micronaut Hardwood

[![Maven Central](https://img.shields.io/maven-central/v/io.micronaut.hardwood/micronaut-hardwood.svg?label=Maven%20Central)](https://search.maven.org/search?q=g:%22io.micronaut.hardwood%22%20AND%20a:%22micronaut-hardwood%22)
[![Build Status](https://github.com/micronaut-projects/micronaut-hardwood/workflows/Java%20CI/badge.svg)](https://github.com/micronaut-projects/micronaut-hardwood/actions)
[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=micronaut-projects_micronaut-hardwood&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=micronaut-projects_micronaut-hardwood)
[![Revved up by Develocity](https://img.shields.io/badge/Revved%20up%20by-Develocity-06A0CE?logo=Gradle&labelColor=02303A)](https://develocity.micronaut.io/scans)

[Apache Parquet](https://parquet.apache.org) support for the Micronaut framework, based on [Hardwood](https://hardwood.dev): annotate a record and its Parquet schema is generated at compile time. Micronaut Serialization reads and writes the files.

## Documentation

See the [Documentation](https://micronaut-projects.github.io/micronaut-hardwood/latest/guide/) for more information.

See the [Snapshot Documentation](https://micronaut-projects.github.io/micronaut-hardwood/snapshot/guide/) for the current development docs.

## Snapshots and Releases

Snapshots are automatically published to [Sonatype Snapshots](https://s01.oss.sonatype.org/content/repositories/snapshots/io/micronaut/) using [GitHub Actions](https://github.com/micronaut-projects/micronaut-hardwood/actions).

See the documentation in the [Micronaut Docs](https://docs.micronaut.io/latest/guide/index.html#usingsnapshots) for how to configure your build to use snapshots.

Releases are published to Maven Central via [GitHub Actions](https://github.com/micronaut-projects/micronaut-hardwood/actions).

Releases are completely automated. To perform a release use the following steps:

* [Publish the draft release](https://github.com/micronaut-projects/micronaut-hardwood/releases). There should be already a draft release created, edit and publish it. The Git Tag should start with `v`. For example `v1.0.0`.
* [Monitor the Workflow](https://github.com/micronaut-projects/micronaut-hardwood/actions?query=workflow%3ARelease) to check it passed successfully.
* If everything went fine, [publish to Maven Central](https://github.com/micronaut-projects/micronaut-hardwood/actions?query=workflow%3A"Maven+Central+Sync").
* Celebrate!
