Set WshShell = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")
scriptDir = fso.GetParentFolderName(WScript.ScriptFullName)
agentDir = fso.GetParentFolderName(scriptDir)
WshShell.CurrentDirectory = agentDir
WshShell.Run "cmd /c node src/index.js --daemon", 0, False
