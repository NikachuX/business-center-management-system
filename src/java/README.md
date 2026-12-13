# Управление коммерческой недвижимостью бизнес-центра

Для запуска нужны JDK 21 и PostgreSQL 18 с утилитами `createdb` и `psql`. Зависимости PostgreSQL JDBC 42.7.15 и dotenv-java 3.2.0 указаны в `pom.xml`. При первой сборке нужен доступ к Maven Central.

## Подготовка базы данных

Команды выполняются в PowerShell из `src/java`. Сервер PostgreSQL должен быть запущен. Для новой базы выполните команды по порядку. 

```powershell
chcp.com 65001
$env:PGCLIENTENCODING = 'UTF8'
$pg = 'C:\Program Files\PostgreSQL\18\bin'
& "$pg\createdb.exe" -h localhost -p 5432 -U postgres -E UTF8 business_center
& "$pg\psql.exe" -X -h localhost -p 5432 -U postgres -d business_center -v ON_ERROR_STOP=1 -f ..\..\db\schema.sql -f ..\..\db\seed.sql
```

Если база уже создана, пропустите `createdb`. 

## Подключение

```powershell
if (!(Test-Path .env)) { Copy-Item .env.example .env }
notepad .env
```

Укажите в `DB_PASSWORD` пароль роли PostgreSQL. Проверьте `DB_HOST`, `DB_PORT`, `DB_NAME` и `DB_USER`. 

## Сборка и запуск

```powershell
.\mvnw.cmd clean package
java -jar .\target\business-center-1.0.jar
```

Для запуска через Maven после сборки выполните `.\mvnw.cmd exec:java`. Для выхода выберите `0`.

## Проверка

1. На исходных данных выберите `2` и введите ID заявки `1`. Сначала выводится помещение 201 за 60 000 руб. в месяц, затем 301 за 54 000 руб. Помещение 202 находится на ремонте, помещение 401 занято по договору.
2. Выберите `9`. Программа сохранит новую заявку, резерв, предложение и подписанный договор на первый подходящий месяц из ближайших двенадцати, начиная со следующего. Ожидаемые статусы заявки, резерва и договора соответственно `contract_signed`, `converted`, `signed`.
3. Выйдите, запустите JAR повторно и выберите `7`. Сверьте номер договора и статусы с результатом предыдущего запуска. Для проверки записей в PostgreSQL выполните команду из той же папки.

```powershell
& "$pg\psql.exe" -X -h localhost -p 5432 -U postgres -d business_center -v ON_ERROR_STOP=1 -f ..\..\db\queries.sql
```
