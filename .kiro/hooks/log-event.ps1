# Kiro hook logger: appends ONE line per event to .kiro\logs\<Log>.
#
# Why this file exists: the four hook definitions used to hold PowerShell source as their "command", but the
# command is run by cmd.exe, which cannot parse it ("(Test-Path was unexpected at this time."). They also read
# $args[0].<field>, but Kiro passes the hook context as JSON on STDIN, never as arguments. This script is started
# with "powershell -File", which both shells understand, and reads that JSON from stdin.
#
# Rules this script follows (hook output is part of the agent's context, and a failing hook must not stop work):
#   * it writes NOTHING to stdout or stderr (stdout of SessionStart / UserPromptSubmit / PreToolUse hooks is
#     forwarded to the model);
#   * it always exits 0, so it can never block an action;
#   * it logs only a fixed whitelist of short fields. Tool inputs, tool outputs, file contents and prompts are
#     never read into the log (they can contain secrets);
#   * the log name must be a plain "<name>.log" inside .kiro\logs; anything else is ignored.
param(
    [Parameter(Mandatory = $true)][string]$Kind,
    [Parameter(Mandatory = $true)][string]$Log
)

$ErrorActionPreference = 'SilentlyContinue'
try {
    if ($Log -notmatch '^[A-Za-z0-9_-]+\.log$' -or $Kind -notmatch '^[A-Za-z0-9_-]{1,40}$') { exit 0 }

    # Context JSON from stdin. Read it only if stdin is a pipe or file; an interactive console would block forever.
    $raw = ''
    if ([Console]::IsInputRedirected) { $raw = [Console]::In.ReadToEnd() }
    $context = $null
    if ($raw.Trim()) { try { $context = $raw | ConvertFrom-Json } catch { $context = $null } }

    # Field name (case and underscores ignored) -> label in the log line. Kiro's exact key names are not
    # documented, so each label accepts the common spellings.
    $wanted = [ordered]@{
        'Event'    = @('hookeventname', 'event', 'trigger')
        'Tool'     = @('toolname', 'tool')
        'File'     = @('filepath', 'path', 'file')
        'Agent'    = @('agentname', 'agent')
        'Task'     = @('taskname', 'task')
        'Duration' = @('durationms', 'duration')
        'Session'  = @('sessionid', 'session')
    }
    $parts = @("Kind=$Kind")
    if ($context -and $context -is [pscustomobject]) {
        $byName = @{}
        foreach ($p in $context.PSObject.Properties) {
            $key = ($p.Name -replace '[^A-Za-z0-9]', '').ToLowerInvariant()
            if ($p.Value -is [string] -or $p.Value -is [ValueType]) { $byName[$key] = [string]$p.Value }   # scalars only
        }
        foreach ($label in $wanted.Keys) {
            foreach ($candidate in $wanted[$label]) {
                if ($byName.ContainsKey($candidate) -and $byName[$candidate]) {
                    $value = ($byName[$candidate] -replace '[\r\n\t]+', ' ').Trim()    # one line per event: no log injection
                    if ($value.Length -gt 200) { $value = $value.Substring(0, 200) + '...' }
                    $parts += "$label=$value"
                    break
                }
            }
        }
    }

    $logDir = Join-Path $PSScriptRoot '..\logs'
    if (-not (Test-Path -LiteralPath $logDir)) { New-Item -ItemType Directory -Path $logDir | Out-Null }
    $line = '{0} - {1}' -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), ($parts -join ' | ')
    Add-Content -LiteralPath (Join-Path $logDir $Log) -Value $line -Encoding UTF8
}
catch { }
exit 0

