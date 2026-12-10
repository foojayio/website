---
title: "The New Payara Community Website Is Live! Plus - What's New In The December 2026 Release"
date: "2026-12-10"
description: "The new Payara Community website is live at payara.org, and the December release brings five security fixes to Payara Community and Azul Payara."
authors:
  - "dominika-tasarz"
image: "Payara-Community-Dec-2026-Release.jpg"
categories:
  - "Jakarta EE"
  - "Payara"
related_posts: []
---

We are very excited to announce that the new Payara Community website is live at [payara.org](https://payara.org): one place to download Payara Community, find the documentation, find out how to contribute and join the conversation on GitHub. The December 2026 release is out as well, so let's see what's new.

## **payara.org - A New Home for Payara Community**

Payara Community stays open source, public, and free to use, and [the new website](https://payara.org) is built around the people who use and improve it. It is simple to find your way around, it puts the community first, and it is open and run by the Payara Foundation. Here is what that means in practice.

### **Simple**

The site is organized around four things: Downloads, Runtimes, Blog, and About. Documentation and code are linked straight from GitHub, so you go from the website to the source in one click.

### **Community First**

[GitHub Discussions](https://github.com/payara/Payara/discussions) replaces the forum. That is where to ask questions and share ideas from now on. GitHub is also the place to contribute, just as before: report an issue, send a fix, or join a discussion.

### **Open & Run By The Payara Foundation**

Payara Community remains open source and free to use. The website is run by the Payara Foundation, and the same open approach applies to the code, the documentation, and the conversation around them.

### **Thank You For Sticking Around**

We know it took us longer than expected to give Payara Community its new home on payara.org. Thank you to everyone who stuck around while we got it ready, and for the support you have shown the project all along. Payara Community has always been shaped by the people who use it, report issues, send fixes and share what they have learned. Let's keep building Payara Community together.

## **What's New In The December 2026 Release**

The December 2026 release brings Payara Community 7.2026.12, as well as Azul Payara Server & Micro 7.7.0, 6.45.0, 5.94.0 & 4.1.2.191.62.

Security is the headline again this month, for Payara Community as well as Azul Payara. Payara Community 7.2026.12 ships five security fixes, including two path traversal issues, HTTP/1.1 request smuggling, and two HTTP/2 denial of service issues. It also fixes a leak of HTTP/2 streams, SSH node passwords showing up in the log, and a problem with restart-deployment-group. For Azul Payara, the same fixes ship across the 7, 6, 5, and 4 branches, with one more on the 6 and 5 lines. The release notes list no breaking changes this cycle.

## **Branches At A Glance**

| **Release**                               | **Jakarta EE** | **MicroProfile** | **Notable this cycle**                                                                |
| ----------------------------------------- | -------------- | ---------------- | ------------------------------------------------------------------------------------- |
| Payara Community 7.2026.12                | 11             | 7.1              | Five security fixes, HTTP/2 stream leak fix, SSH node password log fix, JLine 4.5.0   |
| Azul Payara Server and Micro 7.7.0        | 11             | 7.1              | Five security fixes, HTTP/2 stream leak fix, SSH node password log fix, JLine 4.5.0   |
| Azul Payara Server and Micro 6.45.0       | 10             | 7.1              | Six security fixes, HTTP/2 stream leak fix, SSH node password log fix                 |
| Azul Payara Server and Micro 5.94.0       | 8              | 4.1              | Six security fixes, HTTP/2 stream leak fix, SSH node password log fix                 |
| Azul Payara Server and Micro 4.1.2.191.62 | —              | —                | Four security fixes                                                                   |

## **Security Fixes Patched Across Every Branch**

Five security items ship in Payara Community 7.2026.12 and Azul Payara Server and Micro 7.7.0, 6.45.0, and 5.94.0, and four of them in Azul Payara 4.1.2.191.62:

  - **Path traversal in the Admin REST log viewing endpoint** (CVE-2026-121002).

  - **Path traversal in the administrative payload upload.**

  - **HTTP/1.1 request smuggling** caused by Transfer-Encoding non-conformance.

  - **HTTP/2 control frame flood** leading to denial of service.

  - **HTTP/2 Rapid Reset** denial of service (not applicable to Payara 4).

Advisories with CVE IDs and CVSS scores are published on the [Security Advisories](https://docs.azul.com/payara/security/security-fix-list.html) page as they become available.

Azul Payara 6.45.0 and 5.94.0 carry a sixth: a denial of service caused by repeated HTTP/2 requests.

Shipping the patch across the full supported lifecycle, not only the latest major release, is the practice long-running Azul customers rely on. Azul is a registered CVE Numbering Authority (CNA) under CISA and DHS oversight, with patches backported to every supported version on a published monthly schedule. There is no reason to delay upgrading based on the major-version line you run.

## **What's New In Payara Community 7.2026.12**

![Azul Payara Community December 2026 release banner](Email-Header-Payara-Community-December-2026.jpg)

Payara Community 7.2026.12 ([download here](https://www.azul.com/downloads/azul-payara-community-edition)) is the open-source distribution that tracks the Payara 7 development line, shipping Jakarta EE 11 and MicroProfile 7.1.

This month's release is about security and stability: the fixes above, plus three fixes for problems that show up in running installations.

### **Fixes Worth Knowing About**

  - **Fixed HTTP/2 streams from requests with a body never being released** from the Grizzly HTTP/2 session.

  - **Fixed the SSH node password being printed to the log in plain text.**

  - **Fixed restart-deployment-group leaving instances in a not running state** after it completed successfully.

### **Community Contribution**

Thanks to community contributor **lprimak**, who aligned the Grizzly property so that an encoded backslash is allowed by default (FISH-13556).

### **Component Upgrades**

Apache SSHD moves to **2.20.1** and JLine to **4.5.0**. Elsewhere: OpenTelemetry 1.68.0, OpenTelemetry instrumentation annotations 2.33.1, OpenTelemetry semantic conventions 1.45.0, Felix ConfigAdmin 1.10.0, Felix SCR 2.3.0, json-smart 2.6.1, BCEL 6.14.0, and updated Docker JDKs (25.0.5.1 and 21.0.13.1).

Every fix in the Community release is listed [in the release notes](https://docs.azul.com/payara-community/release-notes/release-notes-7.2026.12.html), if you want to read the change itself.

## **What's New In Azul Payara Server and Micro**

![Azul Payara December 2026 release banner](Email-Header-Azul-Payara-December-2026.jpg)

All four Azul Payara branches carry the security fixes mentioned above. This section covers what else changes on each branch.

### **Azul Payara 7.7.0**

Azul Payara 7.7.0 ([request free trial here](https://www.azul.com/azul-payara-trial/)) is the seventh regular monthly release on the Payara 7 line since Server 7 and Micro 7 reached general availability in May. Server 7.7.0 is Jakarta EE 11 certified across Full Platform, Web Profile, and Core Profile; Micro 7.7.0 implements the Web Profile and Core Profile APIs.

### **Bug Fixes**

  - Fixed HTTP/2 streams from requests with a body never being released from the Grizzly HTTP/2 session.

  - Fixed the SSH node password being printed to the log in plain text.

  - Fixed restart-deployment-group leaving instances in a not running state after it completed successfully.

### **Improvements**

The Grizzly property now allows an encoded backslash by default.

### **Component Upgrades**

Apache SSHD 2.20.1, JLine 4.5.0, OpenTelemetry 1.68.0, OpenTelemetry instrumentation annotations 2.33.1, OpenTelemetry semantic conventions 1.45.0, Felix ConfigAdmin 1.10.0, Felix SCR 2.3.0, json-smart 2.6.1, BCEL 6.14.0, and updated Docker JDKs (25.0.5.1 and 21.0.13.1).

The full list is [in the release notes.](https://docs.azul.com/payara/release-notes/release-notes-7.7.0.html)

### **Azul Payara 6.45.0**

Azul Payara 6.45.0 continues the Jakarta EE 10 line for customers not yet on Payara 7, on MicroProfile 7.1. Alongside the six security fixes, it picks up the three bug fixes above.

**Component upgrades:** Project Reactor 3.8.8, OpenTelemetry instrumentation annotations 2.33.1.

### **Azul Payara 5.94.0**

Azul Payara 5.94.0 retains the javax.\* namespace, Jakarta EE 8, and MicroProfile 4.1 for long-lived applications that have not migrated to the jakarta.\* namespace. It picks up the six security fixes and the three bug fixes above.

### **Azul Payara 4.1.2.191.62**

Azul Payara 4.1.2.191.62 receives four of the security fixes.

## **Azul Payara 6 Is Now MicroProfile 7.1 Compatible**

Azul Payara 6.44.0 is now MicroProfile 7.1 compatible. The compatibility requests were approved this week, so we are sharing the news alongside this release. The compatibility was verified on JDK 11, 17 and 21, which gives Java teams on Jakarta EE 10 a proven runtime for cloud-native microservices. The same MicroProfile 7.1 support carries through to Azul Payara 6.45.0.

## **Looking Ahead**

The Azul Payara product line spans the JDK (Azul Zulu and Azul Prime), the full application server (Azul Payara Server) and the cloud-native runtime (Azul Payara Micro), all from one vendor. The 7, 6, 5, and 4 lines continue to receive monthly security and bug-fix releases on the published schedule, with patches backported across every supported version.

If you are evaluating a move to Payara 7, the jakarta.\* namespace is stable between Jakarta EE 10 and 11, so existing Jakarta EE 10 applications deploy on Payara 7 by upgrading the runtime rather than rewriting the codebase. Migration assessments are available through your Azul account team.

## **Upgrading And Feedback**

We recommend upgrading to the latest release for your line, and strongly so given that security patches are available across every supported branch, from the 7 line down to Payara 4.

Full details, including the complete component upgrade lists, are in the release notes:

  - [Payara Community 7.2026.12](https://docs.azul.com/payara-community/release-notes/release-notes-7.2026.12.html)

  - [Azul Payara Server and Micro 7.7.0](https://docs.azul.com/payara/release-notes/release-notes-7.7.0.html)

  - [Azul Payara Server and Micro 6.45.0](https://docs.azul.com/payara/version/6/release-notes/release-notes-6.45.0.html)

  - [Azul Payara Server and Micro 5.94.0](https://docs.azul.com/payara/version/5/release-notes/release-notes-5.94.0.html)

  - [Azul Payara Server and Micro 4.1.2.191.62](https://docs.azul.com/payara/version/4/release-notes/release-notes-4.1.2.191.62.html)

For upgrade instructions, [see the Payara documentation](https://docs.azul.com/payara/technical-documentation/payara-server-documentation/upgrade-guide/); to report issues, contribute fixes, or follow the Payara 7 roadmap, visit the [Payara GitHub repository](https://github.com/payara/Payara), and for commercial support, contact your [Azul account team.](https://www.azul.com/contact/)

Happy deploying!
