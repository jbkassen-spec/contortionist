@echo off
cd /d "%~dp0"
if not exist .venv\ok (
  py -3 -m venv .venv || goto failed
  .venv\Scripts\python -m pip install -r requirements.txt || goto failed
  echo ok> .venv\ok
)
.venv\Scripts\python contortionist_pc.py %*
pause
exit /b
:failed
echo Setup failed. Install Python 3 from python.org, then run this again.
pause
