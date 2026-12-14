# Release helpers

The release workflow distributes one verified APK through Cloudflare R2, GitHub and Gitee.
Its Python helpers use the standard library. The workflow also uses `gh`, AWS CLI, `aapt`
and `apksigner` supplied by the runner and Android SDK.

- `check_public_tree.py`: checks tracked files, never ignored local credentials.
- `create_update_manifest.py`: builds schema-1 metadata from the actual APK,
  localized notes, and the full source commit.
- `verify_release.py`: checks package/version, signing fingerprint, SHA-256 and
  the exact allowed MFi assets before publication. It never prints key contents
  or certificate subject names.
- `publish_gitee_release.py`: publishes or reconciles identical assets. A timed
  out asset upload is checked through the live release API before another upload;
  release creation is not blindly retried. It cannot prune releases.

Run the regression tests without any network access or credentials:

```sh
python3 -m unittest discover -s tools/release -p 'test_*.py'
```

For arguments, run each helper with `--help`. Gitee credentials are read from
`GITEE_ACCESS_TOKEN`. See the [release guide](../../docs/releasing.md) for the workflow,
targets and manual recovery procedure.
