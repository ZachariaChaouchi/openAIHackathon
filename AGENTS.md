# Working on Hungry Terps

The repository root on `main` is the canonical Hungry Terps app. Start each task from the latest `main` and check open pull requests for overlapping work. Branch from there for changes and integrate them back into `main`.

Edit the existing Java server in `PlateNotes.java` and the interface in `layout.html`. The PlateNotes filenames are used by the launchers and Dockerfile. Live and demo modes are two ways to run this same application.

Rebuild `PlateNotes.jar` after changing the Java source or bundled HTML. Compile with Java 21 and UTF-8, package the compiled classes and layout.html, and test the resulting JAR. Check the menu and save a written rating in demo mode. Verify live imports separately when changing the importer.
