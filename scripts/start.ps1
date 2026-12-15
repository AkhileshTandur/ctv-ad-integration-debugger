$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
New-Item -ItemType Directory -Force lib,out | Out-Null
if (!(Test-Path lib/gson.jar)) { Invoke-WebRequest 'https://repo.maven.apache.org/maven2/com/google/code/gson/gson/2.13.2/gson-2.13.2.jar' -OutFile lib/gson.jar }
if (!(Test-Path lib/postgresql.jar)) { Invoke-WebRequest 'https://repo.maven.apache.org/maven2/org/postgresql/postgresql/42.7.15/postgresql-42.7.15.jar' -OutFile lib/postgresql.jar }
docker compose up -d --wait
if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL startup failed. Start Docker Desktop and retry.' }
javac -cp 'lib/*' -d out src/Main.java
if ($LASTEXITCODE -ne 0) { throw 'Compilation failed' }
java -cp 'out;lib/*' Main
