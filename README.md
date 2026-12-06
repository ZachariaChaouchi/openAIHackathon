# Hungry Terps

<p align="center">
  <strong>This is the link. A server is actively running the app.</strong><br><br>
  <a href="https://hungry-terps.onrender.com/?meal=Dinner&day=2026-12-05"><strong>https://hungry-terps.onrender.com/?meal=Dinner&day=2026-12-05</strong></a>
</p>

Requires Java 21. Double-click Start.cmd on Windows, or run java -jar PlateNotes.jar and open http://localhost:8080. Keep the process running. On a trusted shared network a second device can open http://HOST-LAN-IP:8080 if the host firewall permits it. For cloud hosting, see the Supabase and Render setup below.

Default mode uses UMD location 19 for Yahentamitsi, requests the College Park date, parses meal sections, station headings and official recipe links, and keeps a same-day cache. Repeat requests refresh after 30 minutes. If the source is unavailable the app reports this. For an offline demonstration run java -jar PlateNotes.jar --demo. Sample dishes and reviews are isolated from live data.

Anonymous reviews use a browser cookie. Clearing cookies allows additional votes. Ratings aggregate by recipe across servings. Written reviews show their date and meal. This release implements menu and review functionality. The daily comparison compares recipes within each station across meals on the Updates page. Set OPENAI_API_KEY in the server environment to generate and cache a short OpenAI summary for each changed comparison. The app displays both lists even when a summary is unavailable.

The recipe page researches general recipes with OpenAI, then compares them with the current dining menu. On macOS, run `./StartAI.command` and enter your key in the private popup to start the AI preview on port 8084. You can also set `OPENAI_API_KEY` in the server environment. The four saved recipe guides check menu availability without a key.


## Photo checks
On Windows double-click StartPhotoAI.cmd and enter your own API key at the hidden prompt. Open http://localhost:18381/menu. Other launchers use OPENAI_API_KEY from the server environment. New uploads send the submitted image and dish name to OpenAI for a paid visual check before publication. Mixed plates and approximate matches are welcome. If verification fails, nothing is published. Existing photos are unaffected. Never commit keys.

The Windows photo launcher checks model access and opens the menu. Restricted keys may allow Responses without model lookup. The launcher logs safe error categories and request IDs. Close the launcher to end the session.

## Deploy the Java server with Supabase and Render

Apply the migration in `supabase/migrations/` to the Supabase project, then
set a strong password for its `hungry_terps_app` database role. The role can
access the app's private schema only. Keep the password in the hosting
service's secret settings.

Deploy the Dockerfile as a single Render web service. Point the HTTP health
check at `/healthz`. The server listens on the `PORT` supplied by Render.

| Environment variable | Value |
| --- | --- |
| `SUPABASE_JDBC_URL` | Supabase **Session pooler** JDBC URL, such as `jdbc:postgresql://<pooler-host>:5432/postgres` |
| `SUPABASE_DB_USER` | `hungry_terps_app.<project-ref>` |
| `SUPABASE_DB_PASSWORD` | The app role password, stored as a secret |
| `OPENAI_API_KEY` | Optional server secret. Required to review and publish new dish photos. |

To enable image review on Render, open the service’s **Environment** page,
add `OPENAI_API_KEY` with an OpenAI project key that can call the Responses
API, and choose **Save and deploy**. Review runs on the Java server before an
upload can be published. Render builds from GitHub’s `main` branch. With the
public repository URL configuration, deploy the latest commit from the Render
dashboard after updating `main`.

The first cloud start imports the bundled `plate-data` snapshot if the
database is empty. Later starts restore from Supabase without reimporting the
snapshot. The app saves uploaded photos, item edits, ratings, and reports
before returning success. The original browser cookie identifies the creator
of a community item and the uploader of a photo.

To run just the import with the same cloud environment variables, build the
Docker image and run its Java command with the `--seed-only` flag. The app
verifies the pooler hostname using the bundled [Supabase database CA](https://supabase.com/docs/guides/platform/ssl-enforcement).
