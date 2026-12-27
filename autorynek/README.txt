AutoRynek 1.0.2 - zmiany

- Automatyczne potwierdzanie wybiera wyłącznie papier po prawej stronie okna kontenera.
- Po kliknięciu papieru bot nie klika go ponownie.
- Statystyki i webhook są aktualizowane dopiero po zniknięciu/zmianie okna potwierdzenia, co jest sygnałem odpowiedzi serwera.
- Jeśli serwer nie odpowie w ciągu 10 sekund, kupowanie zostaje zatrzymane, aby uniknąć podwójnego zakupu.

Budowanie:
1. Otwórz folder projektu w IntelliJ IDEA z pluginem Fabric Loom albo użyj Gradle 8.x.
2. Uruchom: gradle build
3. JAR znajdziesz w build/libs/.

Uwaga: w tym środowisku nie ma zainstalowanego Gradle ani wrappera, dlatego nie mogłem skompilować ani przetestować JAR-a.
