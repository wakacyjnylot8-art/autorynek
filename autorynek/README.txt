AutoRynek 1.0.3 - poprawiony przebieg potwierdzania zakupu

Zmiany:
- Po znalezieniu oferty zgodnej z filtrem bot klika jej slot i czeka na GUI potwierdzenia.
- W oknie potwierdzenia szuka papieru po prawej stronie.
- Jeżeli okno nadal pozostaje otwarte, ponawia klikniecie papieru co 350 ms.
- Nie rozpoczyna kolejnego skanowania/zakupu, dopoki okno potwierdzenia nie zniknie.
- Za zakonczenie zakupu uznaje dopiero znikniecie/zastapienie okna potwierdzenia.
- Po zamknieciu okna wraca do rynku i rozpoczyna skanowanie od nowa.
- Po 10 sekundach bez zamkniecia okna zatrzymuje kupowanie, aby nie ryzykowac dalszych klikniec.

Budowanie:
1. Otworz folder projektu w IntelliJ IDEA z pluginem Fabric Loom albo uzyj Gradle.
2. Uruchom: gradle build
3. JAR znajdziesz w build/libs/.

Wymagania projektu: Minecraft 1.21.4, Java 21, Fabric.
Uwaga: plik jest projektem zrodlowym; nie zostal skompilowany ani przetestowany na serwerze w tym srodowisku.
