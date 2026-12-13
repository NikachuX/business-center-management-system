### Java

Нужен **JDK 21 или новее** с командами `javac` и `java`. Сторонние библиотеки не требуются.

**Windows PowerShell**

```powershell
New-Item -ItemType Directory -Force out | Out-Null
$files = Get-ChildItem -Path .\src\java -File -Filter '*.java' | ForEach-Object { $_.FullName }
javac -encoding UTF-8 -d out $files
java -cp out Main
```