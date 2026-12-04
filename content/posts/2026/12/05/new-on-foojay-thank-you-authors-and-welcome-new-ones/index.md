---
title: "New on Foojay: Thank You, Welcome to New Authors, and improvements for JUGs, Authors, Foojay TV and Search"
date: "2026-12-05"
description: "Since the new Foojay went live, more articles and more new authors than ever. A thank you, the numbers on the statistics page, and what else changed."
authors:
  - "frankdelporte"
image: "articles-since-start.png"
categories:
  - "Foojay"
related_posts:
  - "announcing-the-new-foojay"
  - "new-on-foojay-television-statistics-conferences-coming-soon"
  - "how-we-share-foojay-posts-on-social-media"
  - "diagrams-as-code-mermaid-support-on-foojay"
---

Foojay exists because of the people who write for it. **Thank you** to every author who published an article this year, and a warm welcome to the many new authors who sent in their first one.

In September, I [announced the new Foojay](/today/announcing-the-new-foojay/). The idea was that a pull request is closer to what Java developers do all day than a WordPress editor. Two months later, the [statistics page](/statistics/) shows how that worked out.

## Published Articles

2026 is the busiest year since Foojay started, with about 520 articles. In 2025, we published about 330. It's not one lucky month either:

- **October**: about 60 articles.
- **November**: 83 articles, the best month of the year.
- **December**: articles for the next weeks are already scheduled. Check the [Coming soon page](/today/coming-soon/) to see them.

{{< gallery cols="2" >}}
articles-since-start.png | Published articles per year since 2020, with 2026 as the highest
articles-2026.png | Published articles per month in 2026, with a clear growth in October and November
{{< /gallery >}}

## New Authors

The second chart is what makes me super happy and proud of the community. It counts new authors: people who published their first article on Foojay. Most years bring 40 to 60 of them. In 2026, we're almost at 100, and the last two months did most of the work:

- **January to September**: 3 to 9 new authors per month.
- **October**: 18 new authors.
- **November**: 25 new authors.

{{< gallery cols="2" >}}
new-authors-since-start.png | New authors per year since 2020, with almost 100 in 2026
new-authors-2026.png | New authors per month in 2026, with 18 in October and 25 in November
{{< /gallery >}}

Every new author brings a project, an experience or an opinion that Foojay didn't have yet. They also bring their own network, which finds Foojay through that first article.

## Also New

Since [the previous update](/today/new-on-foojay-television-statistics-conferences-coming-soon/), a few smaller (and bigger) things changed.

### Reddit

Every new post is now also shared on [r/foojay](https://www.reddit.com/r/foojay/), next to Bluesky, Mastodon and LinkedIn. Join the subreddit to follow Foojay there, or to start a discussion about an article. [How We Share Foojay Posts on Social Media](/today/how-we-share-foojay-posts-on-social-media/) explains how the posting works.

{{< gallery cols="3" >}}
reddit.jpg | The r/foojay subreddit with the latest Foojay articles
{{< /gallery >}}

### Search

I improved the [search page](/search/). After a search, you can narrow the posts down by year and by category, and every filter shows how many articles it contains. When a search finds nothing, the page suggests the most used categories to browse instead.

{{< gallery cols="3" >}}
search-filter.jpg | A search for "spring" narrowed down to the year 2026 and the category Tutorials, with the number of articles on every filter
{{< /gallery >}}

### Foojay Television

Community members added more channels to [Foojay Television](/tv/) with a pull request. The page itself got a few improvements:

- Foojay now stores the channel avatars itself instead of loading them from Google on every visit.
- The player shows a thumbnail of the selected video and loads YouTube only after you click.

{{< gallery cols="3" >}}
adam.png | The Foojay Television page with a link to the author profile page
{{< /gallery >}}

### Java User Groups

Every Java user group has a page on Foojay, like [foojay.io/jugs/belgianjug](/jugs/belgianjug/). Most of the information on that page still comes from the external World Wide JUGs repository: the name, links, and events.

Each JUG can now enrich its page with an about text, the organizers, a logo, a tagline and extra links. See the [Belgian JUG](/jugs/belgianjug/) or [Amsterdam JUG](https://foojay.io/jugs/amsterdamjug/) pages for examples. Want to add your own? Copy the [JUG template](https://github.com/foojayio/website/blob/main/template/jug.md) and send it in as a pull request.

{{< gallery cols="3" >}}
bejug.jpg | The Belgian Java User Group page, enriched with a logo, tagline, about text and organizers
amsterdamjug.jpg | The Amsterdam Java User Group page with the meetups and links from the external data, and only an organizer added
{{< /gallery >}}

### Author Pages

Author pages got three connections to the rest of the community, and they need nothing from the author to work:

- **Java Champion badge**: when an author is on the [Java Champions list](/java-champions/), the badge shows next to the name, like on the page of [A N M Bazlur Rahman](/today/author/bazlur-rahman/). Foojay matches the author with the list through their profile links or their name.
- **Foojay Television**: when the author has a `youtube:` link that matches a channel on [Foojay Television](/tv/), selecting that channel shows an "Author profile" link. [Lenny Primak](/today/author/lenny-primak/) is an example.
- **Java User Group**: when an author is an organizer in the profile of a JUG, their page says "Organizer of" with a link to that group. For example, [Loïc Magnette](/today/author/loic-magnette/) and [Tom Cools](/today/author/tom-cools/) are two of the organizers of the [Belgian Java User Group](/jugs/belgianjug/).

The page also shows four number cards: articles, views, topics and the year the author started writing for Foojay.

{{< gallery cols="3" >}}
bazlur.jpg | The author page of A N M Bazlur Rahman with the Java Champion badge
foojay-tv.jpg | Foojay Television with the channel avatars and the "Author profile" link for the selected channel
loic.png | The author page of Loïc Magnette, organizer of the Belgian Java User Group
{{< /gallery >}}

{{< tip >}}
Want your Foojay Television channel linked to your profile? Add the `youtube:` link to your [author profile](https://github.com/foojayio/website/blob/main/template/author.md). The channel itself is added in [`tv-channels.yaml`](https://github.com/foojayio/website/blob/main/data/tv-channels.yaml).
{{< /tip >}}

### First Code Contribution

[Jurrie Overgoor](https://github.com/Jurrie) reported that the diagrams in [Diagrams as Code: Mermaid Support on Foojay](/today/diagrams-as-code-mermaid-support-on-foojay/) were broken for visitors with the "reduced motion" preference enabled in their operating system. Our CSS then shortens every animation to 0.01 ms, and Mermaid measures its diagrams in that first fraction of a moment, so the text ended up far too small.

He didn't stop at the [issue](https://github.com/foojayio/website/issues/530): his [pull request](https://github.com/foojayio/website/pull/531) turns off transitions inside SVGs, and he confirmed that the page renders properly again. It's the first code fix for the site itself from the community. Thank you!

### Featured Authors

I rotated the featured authors. After Geertjan Wielenga and Ricardo Mello in November, December belongs to [Markus Spann](/today/author/markus-spann/) and [Angelo Rubini](/today/author/angelo-rubini/). Read more in the [overview for December](/today/featured-foojay-authors-for-december-2026/).

## Your Article Next?

More authors bring more topics, and more topics bring more readers. The article only you can write is the one Foojay misses most.

Write it in Markdown or AsciiDoc and send it as a pull request. [How To Submit Your Next Article On Foojay.io](/today/how-to-submit-your-next-article-on-foojay-io/) explains the steps, and a maintainer schedules it for you.

Do you have an idea for a page or a feature, or did you find something that doesn't work? Open an issue or a pull request in the [Foojay repository on GitHub](https://github.com/foojayio/website), or tell us on [Slack](/today/join-slack-com-t-foojay-signup/).
