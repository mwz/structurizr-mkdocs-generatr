# Contributing

See [Development](README.md#development) for instructions on running the
generator, building the example site and running the tests.

## Pull request labels

When you open a pull request against `main`, the
[labelling workflow](.github/workflows/labeler.yml) applies
[default labels](.github/labeler.yml) based on the branch name and changed
files. It runs once so later pushes preserve any corrections you make.

Before merging, check the [release notes categories](.github/release.yml).
For example, if a `feat/` branch only changes the example site, replace
`enhancement` with `documentation`.

- Add `breaking-change` manually for incompatible changes.
- Use `dependencies` for dependency updates. Add `runtime-dependency` when
  the library ships with the generator.

PRs without a matching label appear under **Other changes**.

## Preview the release notes

Sign in to the [GitHub CLI](https://cli.github.com/) with an account that has
write access to the repository. Run the script from the repository root to
see the changes since the last release.

```bash
./scripts/unreleased.sh
```

The script prints GitHub's release notes as Markdown without creating a tag
or release. GitHub uses the current labels on merged PRs and the configuration
on `main`. Local changes to the rules only affect the preview once merged.
