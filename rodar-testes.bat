@echo off
rem Compila o projeto e os testes do Filter Logs numa pasta temporaria e roda os testes (sem JUnit).
set JDK=C:\Users\filipe.silva.PAXBR\.jdks\ms-17.0.20.1\bin
set SAIDA=out\testes

if exist %SAIDA% rmdir /s /q %SAIDA%
mkdir %SAIDA%
dir /s /b src\*.java test\*.java > %SAIDA%\fontes.txt
"%JDK%\javac" -encoding UTF-8 -cp "lib/*" -d %SAIDA% @%SAIDA%\fontes.txt || goto fim
xcopy /e /i /q src\recursos %SAIDA%\recursos > nul
"%JDK%\java" -cp "%SAIDA%;lib/*" avaliacao.MotorFiltroLogsTeste
"%JDK%\java" -cp "%SAIDA%;lib/*" conexao.LeitorLinhasTeste
"%JDK%\java" -cp "%SAIDA%;lib/*" persistencia.LogsBrutosTeste

:fim
pause
