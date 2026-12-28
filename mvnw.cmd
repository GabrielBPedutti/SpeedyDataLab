@echo off
where mvn.cmd >nul 2>nul
if errorlevel 1 goto findmaven
call mvn.cmd %*
exit /b %ERRORLEVEL%
:findmaven
set "GERADOR_MVN="
for /f "delims=" %%m in ('dir /s /b "%USERPROFILE%\.m2\wrapper\dists\mvn.cmd" 2^>nul') do if not defined GERADOR_MVN set "GERADOR_MVN=%%m"
if not defined GERADOR_MVN goto missing
call "%GERADOR_MVN%" %*
exit /b %ERRORLEVEL%
:missing
echo Maven nao encontrado. Instale Maven 3.9 ou configure seu PATH.
exit /b 1
