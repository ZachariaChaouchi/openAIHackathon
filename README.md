# Hungry Terps
Requires Java 21. Double-click Start.cmd on Windows, or run java -jar PlateNotes.jar and open http://localhost:8080. Keep the process running. On a trusted shared network a second device can open http://HOST-LAN-IP:8080 if the host firewall permits it. For hosting use the included Dockerfile and mount persistent storage at /data.

Default mode uses UMD location 19 for Yahentamitsi, requests the College Park date, parses meal sections, station headings and official recipe links, and keeps a same-day cache. Repeat requests refresh after 30 minutes. If the source is unavailable the app reports this. For an offline demonstration run java -jar PlateNotes.jar --demo. Sample dishes and reviews are isolated from live data.

Anonymous reviews use a browser cookie. Clearing cookies allows additional votes. Ratings aggregate by recipe across servings. Written reviews show their date and meal. This release implements menu and review functionality. The daily comparison compares recipes within each station across meals on the Updates page. Set OPENAI_API_KEY in the server environment to generate and cache a short OpenAI summary for each changed comparison. The app displays both lists even when a summary is unavailable.

The recipe page researches general recipes with OpenAI, then compares them with the current dining menu. On macOS, run `./StartAI.command` and enter your key in the private popup to start the AI preview on port 8084. You can also set `OPENAI_API_KEY` in the server environment. The four saved recipe guides check menu availability without a key.


## Photo checks
On Windows double-click StartPhotoAI.cmd and enter your own API key at the hidden prompt. Open http://localhost:18381/menu. Other launchers use OPENAI_API_KEY from the server environment. New uploads send the submitted image and dish name to OpenAI for a paid visual check before publication. Mixed plates and approximate matches are welcome. If verification fails, nothing is published. Existing photos are unaffected. Never commit keys.

The Windows photo launcher checks model access and opens the menu. Restricted keys may allow Responses without model lookup. The launcher logs safe error categories and request IDs. Close the launcher to end the session.
