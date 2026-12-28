param(
    [string]$MysqlPassword = "root",
    [string]$MysqlHost = "127.0.0.1",
    [int]$MysqlPort = 3306
)

$ErrorActionPreference = "Stop"
$mvn = "C:\Program Files\JetBrains\IntelliJ IDEA Community Edition 2025.2.2\plugins\maven\lib\maven3\bin\mvn.cmd"
if (-not (Test-Path $mvn)) {
    $mvn = "mvn"
}

Write-Host "Checking MySQL service status..." -ForegroundColor Cyan
$svc = Get-Service *mysql* -ErrorAction SilentlyContinue
if ($svc) {
    $svc | Format-Table Name, Status, StartType
}

$env:MYSQL_PASSWORD = $MysqlPassword
$jdbcUrl = "jdbc:mysql://${MysqlHost}:${MysqlPort}/campus_activity?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&createDatabaseIfNotExist=true&allowPublicKeyRetrieval=true&useSSL=false"

Write-Host "Starting Campus Activity System with MySQL 8.0 profile (${MysqlHost}:${MysqlPort}) ..." -ForegroundColor Green
if (Test-Path ".\target\campus-activity-system-1.0.0.jar") {
    java -jar ".\target\campus-activity-system-1.0.0.jar" "--spring.profiles.active=mysql" "--spring.datasource.url=$jdbcUrl" "--spring.datasource.password=$MysqlPassword"
} else {
    & $mvn spring-boot:run "-Dspring-boot.run.profiles=mysql" "-Dspring-boot.run.arguments=--spring.datasource.url=$jdbcUrl --spring.datasource.password=$MysqlPassword"
}
