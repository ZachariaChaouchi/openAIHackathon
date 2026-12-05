# Hungry Terps
Requires Java 21. Double-click Start.cmd on Windows, or run java -jar PlateNotes.jar and open http://localhost:8080. Keep the process running. On a trusted shared network a second device can open http://HOST-LAN-IP:8080 if the host firewall permits it. For hosting use the included Dockerfile and mount persistent storage at /data.

Default mode looks up Yahentamitsi by name on nutrition.umd.edu, requests the College Park date, parses meal sections, station headings and official recipe links, and keeps a same-day cache. Repeat requests refresh after 30 minutes. If the source is unavailable the app reports this. For an offline demonstration run java -jar PlateNotes.jar --demo. Sample dishes and reviews are isolated from live data.

Anonymous reviews use a browser cookie. Clearing cookies allows additional votes. Ratings aggregate by recipe across servings. Written reviews show their date and meal. This release implements menu and review functionality. AI summaries and student photo submissions are future features.
