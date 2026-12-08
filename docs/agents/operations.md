# Read counter worker and Slack announcements

- **`worker/views/`** is a Cloudflare Worker over a D1 table of
  `<section>/<slug> -> (legacy, live)`, routed at `foojay.io/api/views/*`.
  Deployed by hand (`wrangler deploy`), never by CI, because it writes outside
  the repo and needs a credential. Deployed and seeded on 2026-08-24 by IT, so
  `wrangler.toml`'s `database_id` is still the `REPLACE_WITH_D1_DATABASE_ID`
  placeholder and a deploy from here would not work until it is filled in.
  See `worker/views/README.md`, and the read-counter convention below for why
  this exists rather than a hosted analytics service.

### Slack announcements

- **`notify/SlackPosts.java`** posts from the site's own RSS feed through two
  incoming webhooks (secrets `SLACK_WEBHOOK_CONTENT`, `SLACK_WEBHOOK_GENERAL`);
  unset, it prints and exits 0. **"New" is a diff, not remembered state**:
  `build-deploy.yml` saves the live feed before deploying and the `announce`
  job compares it with the new build's, so a scheduled post is announced when it
  goes live. An empty previous feed skips rather than announcing everything.
  `slack-weekly.yml` posts the previous Monday-to-Sunday week every Monday.

