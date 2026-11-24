# Module conformance

`conformance.py static <package>` in a module's CI, `conformance.py live <package> --context <hub>`
against a test hub with the module enabled (plan architecture 08). Every first-party module's
package is under `modules/<name>/package`; out-of-tree modules run the same tool from a release.
