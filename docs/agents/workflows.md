# Workflows and branch protection

### Workflows

- **`build-deploy.yml`** builds with Hugo and deploys to GitHub Pages on push
  to `main` and on `workflow_dispatch` — which is how the two scheduled syncs
  get their data onto the site. It refreshes and commits the generated data
  files **before** the Hugo step, so anything that makes that push fail takes
  the deploy down with it.

  **`hugo-version` is `latest`, here and in `pr-check.yml`**, by decision.
  `peaceiris/actions-hugo` resolves it through `formulae.brew.sh`, so an
  `ECONNRESET` from Homebrew's API can fail a run before Hugo is downloaded:
  re-run it. A Hugo release that changes a template function shows up as a red
  build, not a silent one.

- **Three workflows push to `main`, the concurrency group covers only two, so
  every push RETRIES.** The two syncs share `concurrency: data-sync`;
  `build-deploy.yml` cannot join them, its group being `pages` with
  `cancel-in-progress`. That is not a stale-data bug, it is a lost deploy: the
  push runs before Hugo, so whichever job loses the race fails. All three wrap
  the push in a five-attempt `git pull --rebase --autostash && git push` loop.
  **Don't replace that with concurrency configuration** — pull-then-push is two
  commands and no group setting closes the window between them. And don't read
  `! [rejected] main -> main (fetch first)` as a protection failure; that is
  git's own fast-forward check, where a ruleset says `GH006`.

- **A PUSH BY A WORKFLOW DOES NOT BUILD THE SITE, so the deploy is
  DISPATCHED.** Events triggered by `GITHUB_TOKEN` do not create a workflow
  run, and `workflow_dispatch` is the documented exception. For as long as the
  syncs existed their commits landed and nothing rebuilt — confirmed against
  the run history, not the docs. Both now end with `gh workflow run
  build-deploy.yml --ref main`, and only on runs where a file changed. Their
  commits also carry **`[skip ci]`**, which did nothing under `GITHUB_TOKEN`
  but stops a double build now the pushes use an App token.

  Don't "simplify" this by relying on the push, and don't add a `workflow_run`
  trigger: that fires on every completed sync run, including the majority where
  nothing changed, and would deploy on a timestamp.

- **`publish-scheduled.yml`** is what actually causes a scheduled post to go
  out — see the scheduling convention below. It commits nothing, which makes it
  the cheapest workflow here: no App token, no bypass entry, no toolchain.

- **Protecting `main`. LIVE since 2026-08-31** as a single repository ruleset
  targeting the default branch, carrying *deletion*, *non_fast_forward*,
  *pull_request* and *required_status_checks* (`build-and-validate`), bypassed
  by `Repository admin` and the app. `BRANCH_PROTECTION.md` is the runbook.

  The blocker was never the rules, it was the token: **`GITHUB_TOKEN` cannot be
  granted a bypass** — a ruleset bypass list takes roles, teams, apps and
  deploy keys. So all three workflows mint an App token
  (`actions/create-github-app-token@v2`, app id `4781767`, *Contents: read and
  write* only), guarded by `if: vars.DATA_SYNC_APP_ID != ''` so a fork is
  unaffected. `Require signed commits` stays off, because the bots do not sign.
  The bypass is verified by commit `421fb7b57`, a bot commit landing two
  minutes after the ruleset went active. **A green sync run is not evidence** —
  the one meant to prove it took an early branch and never reached `git push`.

  **Two deployed details differ from what the runbook recommends, and both want
  a decision rather than a rediscovery:**
  - **It is ONE ruleset, and `Repository admin` bypasses it in mode `always`**,
    so an admin currently bypasses *deletion* and *non_fast_forward* too — i.e.
    `main` can be force-pushed or deleted. It wants to be **two**: `main
    integrity` (deletions + force pushes, with an **empty** bypass list, since
    those rules don't block an ordinary push) and `main review` (PR + status
    checks, bypassing admin and the app). A bypass exempts an actor from every
    rule in its own ruleset, which is the whole reason to split.
  - **Required approvals is 1, not 0.** With a single maintainer that is not a
    review gate — GitHub won't let an author approve their own PR, so merges
    happen through the admin bypass rather than the rule. Set it to 0 if the
    intent is "a PR must pass `build-and-validate`".

