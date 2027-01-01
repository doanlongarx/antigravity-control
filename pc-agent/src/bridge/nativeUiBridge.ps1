# Persistent Windows UI Automation 2-way Bridge for official Google Antigravity Desktop ("Antigravity zin")
# Communicates via UTF-8 NDJSON on stdin (commands from Node) and stdout (live PC events + command replies).

[Console]::InputEncoding  = [System.Text.Encoding]::UTF8
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

Add-Type -AssemblyName UIAutomationClient
Add-Type -AssemblyName UIAutomationTypes
Add-Type -AssemblyName System.Windows.Forms

Add-Type -TypeDefinition @"
using System;
using System.IO;
using System.Text;
using System.Threading;
using System.Collections.Concurrent;
using System.Runtime.InteropServices;

public class AgyBridgeWin32 {
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr hWnd);
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] public static extern bool ShowWindowAsync(IntPtr hWnd, int nCmdShow);
  [DllImport("user32.dll")] public static extern bool IsIconic(IntPtr hWnd);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int X, int Y);
  [DllImport("user32.dll")] public static extern bool GetCursorPos(out POINT lpPoint);
  [DllImport("user32.dll")] public static extern void mouse_event(uint dwFlags, uint dx, uint dy, uint dwData, UIntPtr dwExtraInfo);
  [DllImport("user32.dll")] public static extern bool SetProcessDpiAwarenessContext(IntPtr dpiContext);
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();

  public static void EnablePerMonitorDpi() {
    try {
      // DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2 = -4
      if (!SetProcessDpiAwarenessContext(new IntPtr(-4))) {
        SetProcessDPIAware();
      }
    } catch {
      try { SetProcessDPIAware(); } catch {}
    }
  }

  [StructLayout(LayoutKind.Sequential)]
  public struct POINT { public int X; public int Y; }

  public const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
  public const uint MOUSEEVENTF_LEFTUP = 0x0004;

  public static void ClickAt(int x, int y, bool restoreCursor = false) {
    POINT prev = new POINT();
    if (restoreCursor) GetCursorPos(out prev);
    SetCursorPos(x, y);
    Thread.Sleep(35);
    mouse_event(MOUSEEVENTF_LEFTDOWN, 0, 0, 0, UIntPtr.Zero);
    Thread.Sleep(30);
    mouse_event(MOUSEEVENTF_LEFTUP, 0, 0, 0, UIntPtr.Zero);
    if (restoreCursor) {
      Thread.Sleep(25);
      SetCursorPos(prev.X, prev.Y);
    }
  }

  public static readonly ConcurrentQueue<string> Lines = new ConcurrentQueue<string>();
  public static volatile bool Eof = false;

  public static void StartStdinReader() {
    var t = new Thread(() => {
      try {
        using (var sr = new StreamReader(Console.OpenStandardInput(), Encoding.UTF8, false, 4096, true)) {
          string line;
          while ((line = sr.ReadLine()) != null) {
            Lines.Enqueue(line);
          }
        }
      } catch {}
      Eof = true;
    });
    t.IsBackground = true;
    t.Start();
  }
}
"@ -ErrorAction SilentlyContinue

function Emit-Json($obj) {
  $line = ($obj | ConvertTo-Json -Compress -Depth 6)
  [Console]::Out.WriteLine($line)
  [Console]::Out.Flush()
}

$script:cachedPid = 0
$script:cachedHwnd = [IntPtr]::Zero
$script:cachedTitle = ""
$script:agentDoc = $null
$script:msgInput = $null
$script:lastDocScanMs = 0
$script:lastDraftUsedVp = $false

function Get-NowMs { [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() }

function Refresh-AgentHandles([bool]$force = $false) {
  $now = Get-NowMs
  if (-not $force -and $script:agentDoc -ne $null -and ($now - $script:lastDocScanMs) -lt 3500) {
    try {
      $null = $script:agentDoc.Current.Name
      return $true
    } catch {
      $script:agentDoc = $null
      $script:msgInput = $null
    }
  }
  $script:lastDocScanMs = $now

  $proc = Get-Process | Where-Object {
    ($_.ProcessName -match '^Antigravity( IDE)?$') -and
    ($_.MainWindowHandle -ne 0) -and
    ($_.MainWindowTitle)
  } | Select-Object -First 1

  if (-not $proc) {
    $script:cachedPid = 0
    $script:cachedHwnd = [IntPtr]::Zero
    $script:cachedTitle = ""
    $script:agentDoc = $null
    $script:msgInput = $null
    return $false
  }

  $script:cachedPid = [int]$proc.Id
  $script:cachedHwnd = $proc.MainWindowHandle
  $script:cachedTitle = [string]$proc.MainWindowTitle

  try {
    $root = [System.Windows.Automation.AutomationElement]::FromHandle($script:cachedHwnd)
    $docCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Document
    )
    $docs = $root.FindAll([System.Windows.Automation.TreeScope]::Descendants, $docCond)
    $foundDoc = $null
    foreach ($d in $docs) {
      $nm = $d.Current.Name
      if ($nm -and ($nm -match 'Antigravity$') -and ($nm -notmatch 'Antigravity IDE')) {
        $foundDoc = $d
        break
      }
    }
    if (-not $foundDoc -and $docs.Count -gt 0) {
      $foundDoc = $docs[$docs.Count - 1]
    }
    $script:agentDoc = $foundDoc
    if ($script:agentDoc -ne $null) {
      $inpCond = New-Object System.Windows.Automation.PropertyCondition(
        [System.Windows.Automation.AutomationElement]::NameProperty,
        "Message input"
      )
      $allInp = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $inpCond)
      $bestInp = $null
      $bestScore = -1
      foreach ($cand in $allInp) {
        try {
          $ct = $cand.Current.ControlType
          $vpTest = $null
          $hasVp = $cand.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$vpTest)
          if (-not $hasVp -and $ct -ne [System.Windows.Automation.ControlType]::ComboBox -and $ct -ne [System.Windows.Automation.ControlType]::Edit) {
            continue
          }
          $r = $cand.Current.BoundingRectangle
          $score = 0
          if ($ct -eq [System.Windows.Automation.ControlType]::ComboBox -or $ct -eq [System.Windows.Automation.ControlType]::Edit) { $score += 1000 }
          if ($hasVp) { $score += 500 }
          if (-not $cand.Current.IsOffscreen) { $score += 200 }
          if ($r.Width -gt 120 -and $r.Height -ge 20) { $score += 100 }
          if ($score -gt $bestScore) {
            $bestScore = $score
            $bestInp = $cand
          }
        } catch {}
      }
      $script:msgInput = $bestInp
    } else {
      $script:msgInput = $null
    }
    return ($script:agentDoc -ne $null)
  } catch {
    $script:agentDoc = $null
    $script:msgInput = $null
    return $false
  }
}

function Read-MessageInputState {
  if ($script:msgInput -eq $null) { return $null }
  try {
    $vp = $null
    $val = ""
    if ($script:msgInput.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$vp)) {
      $raw = $vp.Current.Value
      if ($null -ne $raw) { $val = [string]$raw }
    } else {
      return $null
    }
    $len = $val.Length
    $cStart = $len
    $cEnd = $len
    # Only query TextPattern when text is non-empty (avoids Chromium UIA empty-range errors; NEVER calls GetText(-1))
    if ($len -gt 0) {
      try {
        $tp = $null
        if ($script:msgInput.TryGetCurrentPattern([System.Windows.Automation.TextPattern]::Pattern, [ref]$tp)) {
          $sels = $tp.GetSelection()
          if ($null -ne $sels -and $sels.Length -gt 0) {
            $sel = $sels[0]
            $docStart = $tp.DocumentRange.Clone()
            $docStart.MoveEndpointByRange(
              [System.Windows.Automation.Text.TextPatternRangeEndpoint]::End,
              $docStart,
              [System.Windows.Automation.Text.TextPatternRangeEndpoint]::Start
            )
            if ($sel.CompareEndpoints(
                [System.Windows.Automation.Text.TextPatternRangeEndpoint]::Start,
                $docStart,
                [System.Windows.Automation.Text.TextPatternRangeEndpoint]::Start
              ) -le 0) {
              $cStart = 0
            } else {
              $pStart = $sel.Clone()
              $pStart.MoveEndpointByRange(
                [System.Windows.Automation.Text.TextPatternRangeEndpoint]::End,
                $pStart,
                [System.Windows.Automation.Text.TextPatternRangeEndpoint]::Start
              )
              $movedStart = [int]$pStart.Move([System.Windows.Automation.Text.TextUnit]::Character, -100000)
              $cStart = [Math]::Max(0, [Math]::Min($len, -$movedStart))
            }

            if ($sel.CompareEndpoints(
                [System.Windows.Automation.Text.TextPatternRangeEndpoint]::End,
                $sel,
                [System.Windows.Automation.Text.TextPatternRangeEndpoint]::Start
              ) -eq 0) {
              $cEnd = $cStart
            } else {
              $pEnd = $sel.Clone()
              $pEnd.MoveEndpointByRange(
                [System.Windows.Automation.Text.TextPatternRangeEndpoint]::Start,
                $pEnd,
                [System.Windows.Automation.Text.TextPatternRangeEndpoint]::End
              )
              $movedEnd = [int]$pEnd.Move([System.Windows.Automation.Text.TextUnit]::Character, -100000)
              $cEnd = [Math]::Max($cStart, [Math]::Min($len, -$movedEnd))
            }
          }
        }
      } catch {
        # Fallback safely to end-of-text cursor
        $cStart = $len
        $cEnd = $len
      }
    } else {
      $cStart = 0
      $cEnd = 0
    }
    $chips = @()
    try {
      $descCond = New-Object System.Windows.Automation.OrCondition(
        (New-Object System.Windows.Automation.PropertyCondition(
          [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
          [System.Windows.Automation.ControlType]::Hyperlink
        )),
        (New-Object System.Windows.Automation.PropertyCondition(
          [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
          [System.Windows.Automation.ControlType]::Button
        ))
      )
      $subEls = $script:msgInput.FindAll([System.Windows.Automation.TreeScope]::Descendants, $descCond)
      foreach ($se in $subEls) {
        $lbl = ([string]$se.Current.Name).Trim()
        if (-not $lbl) { continue }
        $href = ""
        $svp = $null
        if ($se.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$svp)) {
          $href = ([string]$svp.Current.Value).Trim()
        }
        $provider = if ($href -match 'drive\.google\.com|docs\.google\.com') { "drive" }
                    elseif ($href -match 'github\.com') { "github" }
                    elseif ($href -match '^https?://') { "web" }
                    elseif ($lbl -match '\.(mp4|mov|mkv|pdf|docx?|xlsx?|pptx?|png|jpe?g|zip|apk|txt|md)$') { "drive" }
                    else { "mention" }
        $chips += @{
          provider = $provider
          label = $lbl
          url = $href
        }
      }
    } catch {}
    return @{ text = $val; cursorStart = $cStart; cursorEnd = $cEnd; chips = $chips }
  } catch {
    $script:msgInput = $null
  }
  return $null
}

function Parse-DurationTextMs([string]$txt) {
  if (-not $txt) { return 0 }
  $clean = $txt.Trim()
  $totalSec = 0
  if ($clean -match '(\d+)\s*h') { $totalSec += ([int]$Matches[1]) * 3600 }
  if ($clean -match '(\d+)\s*m(?!s)') { $totalSec += ([int]$Matches[1]) * 60 }
  if ($clean -match '(\d+)\s*s') { $totalSec += ([int]$Matches[1]) }
  return $totalSec * 1000
}

function Read-RightPaneLiveExtras {
  $queued = @()
  $elapsedText = ""
  $elapsedMs = 0
  $uiFileChanges = @()
  if ($script:agentDoc -eq $null) {
    return @{ queuedMessages = $queued; liveElapsedText = $elapsedText; liveElapsedMs = $elapsedMs; uiFileChanges = $uiFileChanges }
  }
  try {
    $docRect = $script:agentDoc.Current.BoundingRectangle
    $minX = if ($docRect.Width -gt 0) { $docRect.Left + 400 } else { 400 }
    $composerTop = if ($script:msgInput -ne $null) {
      try { [int][Math]::Round($script:msgInput.Current.BoundingRectangle.Top) } catch { 99999 }
    } else { 99999 }

    $txtCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Text
    )
    $txts = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $txtCond)
    $queuedHeaderY = -1
    $queuedCandidates = @()
    $bestTimerY = -1
    $fcRows = @()
    $plusNodes = @()
    $minusNodes = @()

    foreach ($t in $txts) {
      $tr = $t.Current.BoundingRectangle
      if ($tr.Width -le 0 -or $tr.Height -le 0 -or $tr.Left -lt $minX) { continue }
      $y = [int][Math]::Round($tr.Top)
      $x = [int][Math]::Round($tr.Left)
      $nm = ([string]$t.Current.Name).Trim()
      if (-not $nm) { continue }

      # Capture exact Antigravity Zin "N files changed +A -D" bars
      if ($nm -match '^(\d+)\s+files?\s+changed$') {
        $fcRows += [PSCustomObject]@{ y = $y; x = $x; count = [int]$Matches[1] }
        continue
      }
      if ($nm -match '^\+(\d+)$') {
        $plusNodes += [PSCustomObject]@{ y = $y; x = $x; val = [int]$Matches[1] }
      } elseif ($nm -match '^-(\d+)$') {
        $minusNodes += [PSCustomObject]@{ y = $y; x = $x; val = [int]$Matches[1] }
      }

      if ($nm -match '^Queued\s+Messages(\s+\d+)?$' -or
          $nm -match '^Sends after agent finishes working' -or
          $nm -match '^Waiting on \d+ background task') {
        if ($queuedHeaderY -lt 0 -or $y -lt $queuedHeaderY) { $queuedHeaderY = $y }
        continue
      }

      # Live elapsed timer displayed next to active focus line (e.g. "2m 48s", "45s", "1h 2m")
      if ($y -lt $composerTop -and $nm -match '^(\d+h\s*\d+m|\d+m\s*\d+s|\d+m|\d+s)(\s*[›>])?$') {
        $ms = Parse-DurationTextMs $nm
        if ($ms -gt 0 -and $y -gt $bestTimerY) {
          $bestTimerY = $y
          $elapsedText = ($nm -replace '\s*[›>]$', '').Trim()
          $elapsedMs = $ms
        }
        continue
      }

      if ($y -lt $composerTop) {
        $queuedCandidates += [PSCustomObject]@{ y = $y; text = $nm }
      }
    }

    if ($fcRows.Count -gt 0) {
      foreach ($fc in ($fcRows | Sort-Object -Property y)) {
        $pMatch = $plusNodes | Where-Object { [Math]::Abs($_.y - $fc.y) -le 12 -and $_.x -gt $fc.x } | Sort-Object -Property x | Select-Object -First 1
        $mMatch = $minusNodes | Where-Object { [Math]::Abs($_.y - $fc.y) -le 12 -and $_.x -gt $fc.x } | Sort-Object -Property x | Select-Object -First 1
        if ($null -ne $pMatch -or $null -ne $mMatch) {
          $uiFileChanges += @{
            count = $fc.count
            additions = if ($null -ne $pMatch) { $pMatch.val } else { 0 }
            deletions = if ($null -ne $mMatch) { $mMatch.val } else { 0 }
          }
        }
      }
    }

    if ($queuedHeaderY -gt 0) {
      $idx = 0
      $sortedQ = $queuedCandidates | Where-Object {
        $_.y -gt ($queuedHeaderY + 8) -and
        $_.y -lt ($composerTop - 4) -and
        ($_.text -notmatch '^(\d+|Queued\s+Messages(\s+\d+)?|Sends after agent finishes working.*|Waiting on \d+ background task.*|This conversation is in a different workspace\.?)$')
      } | Sort-Object -Property y
      foreach ($qItem in $sortedQ) {
        $queued += @{
          id = "pc-q-$idx"
          text = $qItem.text
          source = "pc"
        }
        $idx++
      }
    }
  } catch {}
  return @{ queuedMessages = $queued; liveElapsedText = $elapsedText; liveElapsedMs = $elapsedMs; uiFileChanges = $uiFileChanges }
}

$script:lastDraftAttSig = ""
$script:lastDraftAtts = @()

function Read-ComposerDraftAttachments {
  $out = @()
  if ($script:agentDoc -eq $null -or $script:msgInput -eq $null) { return ,$out }
  try {
    if ([AgyBridgeWin32]::IsIconic($script:cachedHwnd)) { return ,$script:lastDraftAtts }
    $mr = $script:msgInput.Current.BoundingRectangle
    if ($mr.Width -le 0 -or $mr.Height -le 0) { return ,$out }
    $boxLeft = $mr.Left - 14
    $boxRight = $mr.Right + 14
    $boxTop = $mr.Top - 96
    $boxBottom = $mr.Top + 12

    $imgCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Image
    )
    $imgs = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $imgCond)
    $thumbs = @()
    foreach ($im in $imgs) {
      $ir = $im.Current.BoundingRectangle
      if ($ir.Width -lt 24 -or $ir.Height -lt 24 -or $ir.Width -gt 120 -or $ir.Height -gt 120) { continue }
      if ($ir.Left -lt $boxLeft -or $ir.Right -gt $boxRight -or $ir.Top -lt $boxTop -or $ir.Top -gt $boxBottom) { continue }
      $nm = ([string]$im.Current.Name).Trim()
      $thumbs += [PSCustomObject]@{
        x = [int][Math]::Round($ir.Left)
        y = [int][Math]::Round($ir.Top)
        w = [int][Math]::Round($ir.Width)
        h = [int][Math]::Round($ir.Height)
        name = if ($nm) { $nm } else { "image_$(($thumbs.Count + 1)).jpg" }
      }
    }

    # Also detect non-image file attachment remove buttons inside the composer top strip
    $btnCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Button
    )
    $btns = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $btnCond)
    $removeBtns = @()
    foreach ($b in $btns) {
      $br = $b.Current.BoundingRectangle
      if ($br.Width -le 0 -or $br.Width -gt 38 -or $br.Height -gt 38) { continue }
      if ($br.Left -lt $boxLeft -or $br.Right -gt $boxRight -or $br.Top -lt $boxTop -or $br.Top -gt $boxBottom) { continue }
      $bn = ([string]$b.Current.Name).Trim()
      if ($bn -match 'remove|delete|dismiss|close|gỡ|xóa' -and $bn -notmatch 'workspace|model|voice|send|cancel') {
        $removeBtns += [PSCustomObject]@{
          x = [int][Math]::Round($br.Left)
          y = [int][Math]::Round($br.Top)
          name = $bn
        }
      }
    }

    $sortedThumbs = $thumbs | Sort-Object -Property x
    $sig = ($sortedThumbs | ForEach-Object { "$($_.x)x$($_.y)x$($_.w)x$($_.h):$($_.name)" }) -join "|"
    if ($sig -eq "" -and $removeBtns.Count -gt 0) {
      $sig = "btn:" + (($removeBtns | ForEach-Object { "$($_.x):$($_.name)" }) -join "|")
    }
    if ($sig -eq $script:lastDraftAttSig) {
      return ,$script:lastDraftAtts
    }
    $script:lastDraftAttSig = $sig

    if ($sortedThumbs.Count -gt 0) {
      $idx = 0
      foreach ($th in $sortedThumbs) {
        $out += @{
          id = "pc-att-$idx-$($th.x)"
          name = $th.name
          mimeType = "image/jpeg"
          isImage = $true
          thumbBase64 = ""
        }
        $idx++
      }
    } elseif ($removeBtns.Count -gt 0) {
      $idx = 0
      foreach ($rb in ($removeBtns | Sort-Object -Property x)) {
        $cleanName = ($rb.name -replace '^(Remove|Delete|Dismiss|Close|Gỡ|Xóa)\s*', '').Trim()
        if (-not $cleanName) { $cleanName = "attachment_$($idx + 1)" }
        $out += @{
          id = "pc-att-file-$idx-$($rb.x)"
          name = $cleanName
          mimeType = "application/octet-stream"
          isImage = $false
          thumbBase64 = ""
        }
        $idx++
      }
    }
    $script:lastDraftAtts = $out
    return ,$out
  } catch {
    return ,$script:lastDraftAtts
  }
}

function Remove-DraftAttachmentInComposer([int]$index = 0) {
  if (-not (Refresh-AgentHandles $true)) { return @{ ok = $false; error = "native_window_not_found" } }
  if ($script:msgInput -eq $null) { return @{ ok = $false; error = "message_input_not_found" } }
  try {
    $mr = $script:msgInput.Current.BoundingRectangle
    $boxLeft = $mr.Left - 14
    $boxRight = $mr.Right + 14
    $boxTop = $mr.Top - 96
    $boxBottom = $mr.Top + 12
    $btnCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Button
    )
    $btns = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $btnCond)
    $removeBtns = @()
    foreach ($b in $btns) {
      $br = $b.Current.BoundingRectangle
      if ($br.Width -le 0 -or $br.Width -gt 38 -or $br.Height -gt 38) { continue }
      if ($br.Left -lt $boxLeft -or $br.Right -gt $boxRight -or $br.Top -lt $boxTop -or $br.Top -gt $boxBottom) { continue }
      $bn = ([string]$b.Current.Name).Trim()
      if ($bn -match 'remove|delete|dismiss|close|gỡ|xóa|^×$|^x$' -and $bn -notmatch 'workspace|model|voice|send|cancel') {
        $removeBtns += [PSCustomObject]@{ el = $b; x = [int]$br.Left; name = $bn }
      }
    }
    $sorted = $removeBtns | Sort-Object -Property x
    if ($sorted.Count -eq 0) {
      $script:lastDraftAttSig = ""
      $script:lastDraftAtts = @()
      return @{ ok = $false; error = "remove_button_not_found"; clearedStale = $true }
    }
    if ($index -lt 0) {
      # Clear all
      foreach ($it in ($sorted | Sort-Object -Property x -Descending)) {
        $inv = $null
        if ($it.el.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$inv)) {
          $inv.Invoke()
          Start-Sleep -Milliseconds 60
        }
      }
      $script:lastDraftAttSig = ""
      $script:lastDraftAtts = @()
      return @{ ok = $true; cleared = $sorted.Count }
    }
    $pick = $sorted[[Math]::Min($index, $sorted.Count - 1)]
    $inv = $null
    if ($pick.el.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$inv)) {
      $inv.Invoke()
      $script:lastDraftAttSig = "__dirty__"
      return @{ ok = $true; removed = $pick.name }
    }
  } catch {
    return @{ ok = $false; error = $_.Exception.Message }
  }
  return @{ ok = $false; error = "invoke_failed" }
}

function Read-SidebarItems([string]$activeConvTitle = "") {
  $items = @()
  if ($script:agentDoc -eq $null) { return $items }
  try {
    $docRect = $script:agentDoc.Current.BoundingRectangle
    $maxSidebarX = if ($docRect.Width -gt 0) { $docRect.Left + 460 } else { 680 }

    $convHeaderY = -1
    $btnCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Button
    )
    $btns = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $btnCond)
    foreach ($b in $btns) {
      $nm = ([string]$b.Current.Name).Trim()
      if ($nm -ieq "Conversations") {
        $br = $b.Current.BoundingRectangle
        if ($br.Width -gt 0 -and $br.Left -lt $maxSidebarX) {
          $convHeaderY = [int][Math]::Round($br.Top)
          break
        }
      }
    }

    $ages = @()
    $txtCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Text
    )
    $txts = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $txtCond)
    foreach ($t in $txts) {
      $tr = $t.Current.BoundingRectangle
      if ($tr.Width -le 0 -or $tr.Left -ge $maxSidebarX) { continue }
      $tn = ([string]$t.Current.Name).Trim()
      if ($tn -match '^(\d+[smhdw]|now|just now)$') {
        $ages += @{ y = [int][Math]::Round($tr.Top); text = $tn }
      }
    }

    $linkCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Hyperlink
    )
    $links = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $linkCond)
    $rawLinks = @()
    foreach ($l in $links) {
      $lr = $l.Current.BoundingRectangle
      if ($lr.Width -le 0 -or $lr.Height -le 0 -or $lr.Left -ge $maxSidebarX) { continue }
      $vp = $null
      $href = ""
      if ($l.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$vp)) {
        $href = [string]$vp.Current.Value
      }
      if ($href -match '/c/([0-9a-fA-F-]{8,})') {
        $cid = $Matches[1]
        $nm = ([string]$l.Current.Name).Trim()
        if ($nm) {
          $rawLinks += [PSCustomObject]@{
            conversationId = $cid
            title = $nm
            y = [int][Math]::Round($lr.Top)
          }
        }
      }
    }

    $sorted = $rawLinks | Sort-Object -Property y
    $idx = 0
    foreach ($entry in $sorted) {
      $ageText = ""
      $bestDist = 24
      foreach ($a in $ages) {
        $d = [Math]::Abs($a.y - $entry.y)
        if ($d -lt $bestDist) {
          $bestDist = $d
          $ageText = $a.text
        }
      }
      $isPinned = ($convHeaderY -gt 0 -and $entry.y -lt $convHeaderY)
      $isAct = $false
      if ($activeConvTitle -and $entry.title) {
        if ($activeConvTitle -ieq $entry.title -or
            $activeConvTitle.StartsWith($entry.title, [StringComparison]::OrdinalIgnoreCase) -or
            $entry.title.StartsWith($activeConvTitle, [StringComparison]::OrdinalIgnoreCase)) {
          $isAct = $true
        }
      }
      $items += @{
        conversationId = $entry.conversationId
        title = $entry.title
        pinned = $isPinned
        order = $idx
        ageText = $ageText
        isActive = $isAct
      }
      $idx++
    }
  } catch {}
  return $items
}

function Read-PcUiSnapshot([bool]$includeSidebar = $false) {
  $ok = Refresh-AgentHandles $false
  if (-not $ok) {
    return @{
      nativeWindowOpen = $false
      windowTitle = ""
      pid = 0
      draft = ""
      draftCursorStart = 0
      draftCursorEnd = 0
      draftChips = @()
      modelText = ""
      permissionText = ""
      conversationTitle = ""
      hasAcceptAll = $false
      hasRejectAll = $false
      pendingFilesHeader = ""
      queuedMessages = @()
      liveElapsedText = ""
      liveElapsedMs = 0
      sidebarItems = $null
    }
  }
  $inputState = Read-MessageInputState
  if ($null -eq $inputState) {
    Refresh-AgentHandles $true | Out-Null
    $inputState = Read-MessageInputState
    if ($null -eq $inputState) { $inputState = @{ text = ""; cursorStart = 0; cursorEnd = 0; chips = @() } }
  }
  $draft = [string]$inputState.text
  $draftCursorStart = [int]$inputState.cursorStart
  $draftCursorEnd = [int]$inputState.cursorEnd
  $draftChips = if ($null -ne $inputState.chips) { $inputState.chips } else { @() }

  $modelText = ""
  $permText = ""
  $convTitle = ""
  $hasAcceptAll = $false
  $hasRejectAll = $false
  $pendingFilesHeader = ""
  try {
    $btnCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Button
    )
    $btns = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $btnCond)
    foreach ($b in $btns) {
      $nm = ([string]$b.Current.Name).Trim()
      if (-not $modelText -and $nm.StartsWith("Select model, current:")) {
        $modelText = $nm
      } elseif (-not $permText -and $nm.StartsWith("Agent permissions preset:")) {
        $permText = $nm
      } elseif ($nm -ieq "Accept all" -or $nm -match '^Accept all\b') {
        $hasAcceptAll = $true
      } elseif ($nm -ieq "Reject all" -or $nm -match '^Reject all\b') {
        $hasRejectAll = $true
      } elseif ($nm -match '^\d+\s+Files?\s+With\s+Changes') {
        $pendingFilesHeader = $nm
      }
    }
    $docName = [string]$script:agentDoc.Current.Name
    if ($docName) {
      $parts = $docName -split ' - '
      if ($parts.Length -ge 1) { $convTitle = $parts[0].Trim() }
    }
  } catch {}

  $extras = Read-RightPaneLiveExtras
  $draftAtts = Read-ComposerDraftAttachments

  $sidebarItems = $null
  if ($includeSidebar) {
    $sidebarItems = Read-SidebarItems $convTitle
  }

  return @{
    nativeWindowOpen = $true
    windowTitle = $script:cachedTitle
    pid = $script:cachedPid
    draft = $draft
    draftCursorStart = $draftCursorStart
    draftCursorEnd = $draftCursorEnd
    draftChips = $draftChips
    draftAttachments = if ($null -eq $draftAtts) { @() } else { @($draftAtts) }
    modelText = $modelText
    permissionText = $permText
    conversationTitle = $convTitle
    hasAcceptAll = $hasAcceptAll
    hasRejectAll = $hasRejectAll
    pendingFilesHeader = $pendingFilesHeader
    queuedMessages = $extras.queuedMessages
    liveElapsedText = $extras.liveElapsedText
    liveElapsedMs = $extras.liveElapsedMs
    uiFileChanges = $extras.uiFileChanges
    sidebarItems = $sidebarItems
  }
}

function Set-ComposerCursor([int]$cursorStart, [int]$cursorEnd, [int]$textLen) {
  if ($script:msgInput -eq $null -or $cursorStart -lt 0) { return $false }
  try {
    $tp = $null
    if ($script:msgInput.TryGetCurrentPattern([System.Windows.Automation.TextPattern]::Pattern, [ref]$tp)) {
      $s = [Math]::Max(0, [Math]::Min($textLen, $cursorStart))
      $e = [Math]::Max($s, [Math]::Min($textLen, $cursorEnd))
      $r = $tp.DocumentRange.Clone()
      $r.MoveEndpointByRange(
        [System.Windows.Automation.Text.TextPatternRangeEndpoint]::End,
        $r,
        [System.Windows.Automation.Text.TextPatternRangeEndpoint]::Start
      )
      if ($s -gt 0) {
        $null = $r.Move([System.Windows.Automation.Text.TextUnit]::Character, $s)
      }
      if ($e -gt $s) {
        $null = $r.MoveEndpointByUnit(
          [System.Windows.Automation.Text.TextPatternRangeEndpoint]::End,
          [System.Windows.Automation.Text.TextUnit]::Character,
          ($e - $s)
        )
      }
      $r.Select()
      return $true
    }
  } catch {}
  return $false
}

function Set-ComposerText([string]$text, [bool]$allowClipboardFallback = $true, [int]$cursorStart = -1, [int]$cursorEnd = -1, [bool]$forceClipboard = $false, [bool]$forceRefresh = $false) {
  # Fast-path: reuse cached $script:msgInput handle to avoid slow 200ms-1000ms Electron UIA tree scans on every keystroke!
  $needRefresh = $forceRefresh -or ($script:msgInput -eq $null) -or ($script:cachedHwnd -eq [IntPtr]::Zero)
  if (-not $needRefresh) {
    try {
      $null = $script:msgInput.Current.Name
    } catch {
      $needRefresh = $true
    }
  }
  if ($needRefresh) {
    if (-not (Refresh-AgentHandles $true)) { return @{ ok = $false; error = "native_window_not_found" } }
    if ($script:msgInput -eq $null) { return @{ ok = $false; error = "message_input_not_found" } }
  }

  # 0. Fast-path: if text is already identical and only cursor moved, move caret without rewriting text!
  try {
    $vpCheck = $null
    if ($script:msgInput.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$vpCheck)) {
      $curVal = [string]$vpCheck.Current.Value
      if ($curVal -eq $text -and -not $forceClipboard) {
        if ($cursorStart -ge 0) {
          $cEndEff = if ($cursorEnd -ge $cursorStart) { $cursorEnd } else { $cursorStart }
          $moved = Set-ComposerCursor $cursorStart $cEndEff $text.Length
          return @{ ok = $true; method = "uia_cursor_only"; cursorApplied = $moved }
        }
        return @{ ok = $true; method = "noop_same_text" }
      }
    }
  } catch {
    # Handle went stale; refresh once and retry
    if (-not (Refresh-AgentHandles $true)) { return @{ ok = $false; error = "native_window_not_found" } }
    if ($script:msgInput -eq $null) { return @{ ok = $false; error = "message_input_not_found" } }
  }

  # 1. Try silent direct ValuePattern.SetValue (zero focus steal, ~5-15ms!)
  # Note: When submitting or text contains a Google Drive link with forceClipboard, use clipboard paste so Antigravity zin converts it into an inline Drive chip!
  $hasDriveUrl = ($text -match 'https?://(drive|docs)\.google\.com/')
  if (-not $forceClipboard -and -not $hasDriveUrl) {
    try {
      $vp = $null
      if ($script:msgInput.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$vp)) {
        if (-not $vp.Current.IsReadOnly) {
          $vp.SetValue($text)
          # Poll up to 140ms so Chromium/ProseMirror commits short inputs like "Ok" before verification
          $vpDeadline = (Get-NowMs) + 140
          while ((Get-NowMs) -lt $vpDeadline) {
            $verify = [string]$vp.Current.Value
            if ($verify -eq $text) {
              if ($cursorStart -ge 0) {
                $cEndEff = if ($cursorEnd -ge $cursorStart) { $cursorEnd } else { $cursorStart }
                $null = Set-ComposerCursor $cursorStart $cEndEff $text.Length
              }
              $script:lastDraftUsedVp = $true
              return @{ ok = $true; method = "uia_value_pattern" }
            }
            Start-Sleep -Milliseconds 20
          }
        }
      }
    } catch {}
  }

  if (-not $allowClipboardFallback) {
    return @{ ok = $false; error = "value_pattern_did_not_stick" }
  }

  # 2. Focus Message input cleanly and paste UTF-8 text via clipboard (preserving original clipboard)
  try {
    if ([AgyBridgeWin32]::IsIconic($script:cachedHwnd)) {
      [AgyBridgeWin32]::ShowWindowAsync($script:cachedHwnd, 9) | Out-Null
      Start-Sleep -Milliseconds 120
    }
    [AgyBridgeWin32]::SetForegroundWindow($script:cachedHwnd) | Out-Null
    $fgDeadline = (Get-NowMs) + 450
    while ([AgyBridgeWin32]::GetForegroundWindow() -ne $script:cachedHwnd -and (Get-NowMs) -lt $fgDeadline) {
      Start-Sleep -Milliseconds 25
      [AgyBridgeWin32]::SetForegroundWindow($script:cachedHwnd) | Out-Null
    }
    $fgOk = ([AgyBridgeWin32]::GetForegroundWindow() -eq $script:cachedHwnd)
    # ProseMirror contenteditable inside Electron often ignores SetFocus() when empty ("\n") until clicked inside!
    try { $script:msgInput.SetFocus() } catch {}
    if ($fgOk -and $text.Length -gt 0) {
      try {
        $mrClick = $script:msgInput.Current.BoundingRectangle
        if ($mrClick.Width -gt 40 -and $mrClick.Height -gt 16 -and -not $script:msgInput.Current.IsOffscreen) {
          $cx = [int][Math]::Round($mrClick.Left + [Math]::Min(80.0, $mrClick.Width / 2.0))
          # Target top editable line instead of middle of a tall multiline composer
          $cy = [int][Math]::Round($mrClick.Top + [Math]::Min(24.0, $mrClick.Height / 2.0))
          [AgyBridgeWin32]::ClickAt($cx, $cy, $true)
        }
      } catch {}
    }
    Start-Sleep -Milliseconds $(if ($fgOk) { 85 } else { 130 })

    $prevClip = $null
    try { if ([System.Windows.Forms.Clipboard]::ContainsText()) { $prevClip = [System.Windows.Forms.Clipboard]::GetText() } } catch {}

    $pasteMatched = $false
    $usedMethod = "uia_focus_paste"
    [System.Windows.Forms.SendKeys]::SendWait("^a")
    Start-Sleep -Milliseconds 35
    if ($text.Length -eq 0) {
      [System.Windows.Forms.SendKeys]::SendWait("{BACKSPACE}")
      Start-Sleep -Milliseconds 50
      $pasteMatched = $true
    } else {
      $waitMs = if ($text.Length -gt 2000) { 1400 } elseif ($text.Length -gt 400) { 750 } else { 450 }
      $minMatchLen = [Math]::Max(1, [int]($text.Length * 0.92))
      [System.Windows.Forms.Clipboard]::SetText($text)
      Start-Sleep -Milliseconds 55
      [System.Windows.Forms.SendKeys]::SendWait("^v")
      # Electron/Chromium reads clipboard asynchronously after Ctrl+V — wait until text sticks BEFORE restoring previous clipboard!
      $waitDeadline = (Get-NowMs) + $waitMs
      while ((Get-NowMs) -lt $waitDeadline) {
        Start-Sleep -Milliseconds 40
        try {
          $vpNow = $null
          if ($script:msgInput.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$vpNow)) {
            $valNow = [string]$vpNow.Current.Value
            if ($valNow.Trim().Length -gt 0 -and ($valNow -eq $text -or $valNow.Length -ge $minMatchLen)) {
              $pasteMatched = $true
              break
            }
          }
        } catch {}
      }
      # Second-pass paste: click exact center of Message input if first Ctrl+V left composer empty ("\n")
      if (-not $pasteMatched) {
        try {
          if ($fgOk) {
            $mrMid = $script:msgInput.Current.BoundingRectangle
            if ($mrMid.Width -gt 40 -and $mrMid.Height -gt 16 -and -not $script:msgInput.Current.IsOffscreen) {
              $mx = [int][Math]::Round($mrMid.Left + $mrMid.Width / 2.0)
              $my = [int][Math]::Round($mrMid.Top + $mrMid.Height / 2.0)
              [AgyBridgeWin32]::ClickAt($mx, $my, $true)
            }
          }
          try { $script:msgInput.SetFocus() } catch {}
          Start-Sleep -Milliseconds 70
          [System.Windows.Forms.Clipboard]::SetText($text)
          Start-Sleep -Milliseconds 45
          [System.Windows.Forms.SendKeys]::SendWait("^a")
          Start-Sleep -Milliseconds 30
          [System.Windows.Forms.SendKeys]::SendWait("^v")
          $waitDeadline2 = (Get-NowMs) + $waitMs
          while ((Get-NowMs) -lt $waitDeadline2) {
            Start-Sleep -Milliseconds 40
            $vpNow2 = $null
            if ($script:msgInput.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$vpNow2)) {
              $valNow2 = [string]$vpNow2.Current.Value
              if ($valNow2.Trim().Length -gt 0 -and ($valNow2 -eq $text -or $valNow2.Length -ge $minMatchLen)) {
                $pasteMatched = $true
                $usedMethod = "uia_center_paste"
                break
              }
            }
          }
        } catch {}
      }
      # Fallback for short plain ASCII text (e.g. "O", "Ok") if Electron dropped Ctrl+V on wake-up
      if (-not $pasteMatched -and $text.Length -le 12 -and $text -match '^[A-Za-z0-9 .,!?_-]+$') {
        [System.Windows.Forms.SendKeys]::SendWait("^a")
        Start-Sleep -Milliseconds 25
        [System.Windows.Forms.SendKeys]::SendWait($text)
        Start-Sleep -Milliseconds 120
        try {
          $vpChk = $null
          if ($script:msgInput.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$vpChk)) {
            $valChk = [string]$vpChk.Current.Value
            if ($valChk.Trim() -eq $text.Trim()) {
              $pasteMatched = $true
              $usedMethod = "uia_focus_sendkeys"
            }
          }
        } catch {}
      }
      # Last-resort fallback for medium/long text when Ctrl+V still left composer empty: ValuePattern.SetValue + space/backspace nudge to flush ProseMirror JS state!
      if (-not $pasteMatched) {
        try {
          $vpFb = $null
          if ($script:msgInput.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$vpFb) -and -not $vpFb.Current.IsReadOnly) {
            $vpFb.SetValue($text)
            Start-Sleep -Milliseconds 90
            try { $script:msgInput.SetFocus() } catch {}
            Start-Sleep -Milliseconds 35
            [System.Windows.Forms.SendKeys]::SendWait("{END} {BACKSPACE}")
            Start-Sleep -Milliseconds 90
            $valFb = [string]$vpFb.Current.Value
            if ($valFb.Trim().Length -gt 0 -and ($valFb -eq $text -or $valFb.Length -ge $minMatchLen)) {
              $pasteMatched = $true
              $usedMethod = "uia_vp_nudge"
            }
          }
        } catch {}
      }
      Start-Sleep -Milliseconds 35
    }
    try { if ($null -ne $prevClip) { [System.Windows.Forms.Clipboard]::SetText($prevClip) } } catch {}
    if ($cursorStart -ge 0 -and $text.Length -gt 0) {
      $cEndEff = if ($cursorEnd -ge $cursorStart) { $cursorEnd } else { $cursorStart }
      $null = Set-ComposerCursor $cursorStart $cEndEff $text.Length
    }
    $script:lastDraftUsedVp = $false
    return @{ ok = $true; method = $usedMethod; fgOk = $fgOk; matched = $pasteMatched }
  } catch {
    return @{ ok = $false; error = $_.Exception.Message }
  }
}

function Normalize-CompareText([string]$s) {
  if ($null -eq $s) { return "" }
  return (($s -replace "\r\n", "`n" -replace "\r", "`n") -replace "[ \t]+\n", "`n").Trim()
}

function Test-PromptMatchesComposer([string]$expectedText, $state) {
  if ($null -eq $state) { return $false }
  $exp = Normalize-CompareText $expectedText
  $act = Normalize-CompareText ([string]$state.text)
  if ($exp.Length -eq 0) { return ($act.Length -eq 0) }
  if ($act -eq $exp) { return $true }

  # Strip whitespace differences (Electron/ProseMirror may turn newlines/spaces into single spaces or collapse Drive URLs into inline chips)
  $expCompact = ($exp -replace '\s+', ' ').Trim()
  $actCompact = ($act -replace '\s+', ' ').Trim()
  if ($actCompact -eq $expCompact) { return $true }

  # If prompt contains Google Drive URLs, Antigravity zin converts URLs into inline chip elements inside msgInput!
  $driveMatches = [regex]::Matches($expCompact, 'https?://(?:drive|docs)\.google\.com/[^\s<>()]+')
  if ($driveMatches.Count -gt 0) {
    $expNoUrls = ($expCompact -replace 'https?://(?:drive|docs)\.google\.com/[^\s<>()]+', '').Trim()
    $expNoUrls = ($expNoUrls -replace '\s+', ' ').Trim()
    $chips = if ($null -ne $state.chips) { $state.chips } else { @() }
    $chipCount = ($chips | Where-Object { $_.provider -eq "drive" -or $_.url -match '(drive|docs)\.google\.com' }).Count
    if ($expNoUrls.Length -eq 0) {
      return ($chipCount -ge $driveMatches.Count -or $actCompact.Contains($driveMatches[0].Value))
    }
    $textOk = ($actCompact.Contains($expNoUrls) -or ($expNoUrls.Length -ge 8 -and $actCompact.Length -ge [int]($expNoUrls.Length * 0.92)))
    if ($textOk -and ($chipCount -ge $driveMatches.Count -or $actCompact.Contains($driveMatches[0].Value))) {
      return $true
    }
  }

  return $false
}

function Paste-AttachmentFiles([string[]]$paths) {
  if ($null -eq $paths -or $paths.Count -eq 0) { return @{ ok = $true; attachedCount = 0; missing = @() } }
  $valid = @()
  $missing = @()
  foreach ($p in $paths) {
    if ($p -and (Test-Path -LiteralPath $p -PathType Leaf)) { $valid += $p }
    elseif ($p) { $missing += $p }
  }
  if ($valid.Count -eq 0) { return @{ ok = $false; attachedCount = 0; missing = $missing } }

  try {
    if ([AgyBridgeWin32]::IsIconic($script:cachedHwnd)) {
      [AgyBridgeWin32]::ShowWindowAsync($script:cachedHwnd, 9) | Out-Null
      Start-Sleep -Milliseconds 120
    }
    [AgyBridgeWin32]::SetForegroundWindow($script:cachedHwnd) | Out-Null
    Start-Sleep -Milliseconds 60
    try { $script:msgInput.SetFocus() } catch {}
    Start-Sleep -Milliseconds 40

    $prevClipData = $null
    try {
      if ([System.Windows.Forms.Clipboard]::ContainsText()) { $prevClipData = [System.Windows.Forms.Clipboard]::GetText() }
    } catch {}

    $beforeChips = 0
    try {
      $stBefore = Read-MessageInputState
      if ($null -ne $stBefore -and $null -ne $stBefore.chips) { $beforeChips = $stBefore.chips.Count }
    } catch {}

    # Put actual files (images, audio, video, pdf, docs...) into Windows FileDropList & paste once via Ctrl+V
    $col = New-Object System.Collections.Specialized.StringCollection
    foreach ($fp in $valid) { $null = $col.Add($fp) }
    [System.Windows.Forms.Clipboard]::SetFileDropList($col)
    Start-Sleep -Milliseconds 60
    [System.Windows.Forms.SendKeys]::SendWait("^v")

    # Wait up to 2.2s for Antigravity zin to ingest attachments into composer
    $afterChips = $beforeChips
    $attachedDetected = $false
    for ($i = 0; $i -lt 11; $i++) {
      Start-Sleep -Milliseconds 200
      $stNow = Read-MessageInputState
      if ($null -ne $stNow -and $null -ne $stNow.chips) {
        $afterChips = $stNow.chips.Count
        if ($afterChips -gt $beforeChips) {
          $attachedDetected = $true
          break
        }
      }
    }

    try { if ($null -ne $prevClipData) { [System.Windows.Forms.Clipboard]::SetText($prevClipData) } } catch {}

    return @{
      ok = $true
      attachedCount = $valid.Count
      chipDelta = ($afterChips - $beforeChips)
      chipsVerified = $attachedDetected
      missing = $missing
      validPaths = $valid
    }
  } catch {
    return @{ ok = $false; error = $_.Exception.Message; attachedCount = 0; missing = $missing }
  }
}

function Submit-ComposerPrompt([string]$text, [string[]]$attachmentPaths = @(), [bool]$verifyExact = $true) {
  if (-not (Refresh-AgentHandles $true)) { return @{ ok = $false; error = "native_window_not_found" } }
  if ($script:msgInput -eq $null) { return @{ ok = $false; error = "message_input_not_found" } }

  $effectiveText = [string]$text
  $attachedCount = 0

  # 1. Stage & paste real attachments (images, audio, video, documents...) FIRST so Antigravity zin renders them!
  if ($null -ne $attachmentPaths -and $attachmentPaths.Count -gt 0) {
    $attRes = Paste-AttachmentFiles $attachmentPaths
    if (-not $attRes.ok) {
      return @{ ok = $false; error = "attachment_paste_failed:$($attRes.error)"; missing = $attRes.missing }
    }
    if ($attRes.missing -and $attRes.missing.Count -gt 0) {
      return @{ ok = $false; error = "attachment_missing_on_pc"; missing = $attRes.missing }
    }
    $attachedCount = [int]$attRes.attachedCount
    # If Electron composer did not show UI chip count increase (e.g. non-image binary), also include exact verified PC path references in text so nothing is lost!
    if (-not $attRes.chipsVerified -and $attRes.validPaths) {
      $refs = ($attRes.validPaths | ForEach-Object { "[Tệp đính kèm: $_]" }) -join "`n"
      $effectiveText = if ($effectiveText.Trim().Length -gt 0) { "$effectiveText`n$refs" } else { $refs }
    }
  }

  # 2. Check if Antigravity zin already holds exact complete prompt via real InputEvent (NOT ValuePattern.SetValue, which can leave ProseMirror JS state 1 char behind!)
  $alreadyMatches = $false
  if ($attachedCount -eq 0 -and $effectiveText.Trim().Length -gt 0 -and -not $script:lastDraftUsedVp) {
    $preState = Read-MessageInputState
    if (Test-PromptMatchesComposer $effectiveText $preState) {
      $alreadyMatches = $true
    }
  }

  # ALWAYS commit submitted prompts via real clipboard InputEvent (Ctrl+A + Ctrl+V) or SendKeys fallback
  # so ProseMirror's internal editorState never lags behind UIA ValuePattern and drops trailing chars (e.g. "Test" -> "Tes")!
  $needsPaste = $true
  $lastSetRes = $null
  if (-not $alreadyMatches) {
    $setRes = Set-ComposerText $effectiveText $true -1 -1 $needsPaste $false
    $lastSetRes = $setRes
    if (-not $setRes.ok) { return $setRes }
  }

  # 3. STRICT VERIFICATION GATE: Do NOT press Enter / click Send until Antigravity zin's composer ACTUALLY holds the complete text!
  if ($verifyExact -and $effectiveText.Trim().Length -gt 0 -and -not $alreadyMatches) {
    $verified = $false
    $lastState = $null
    $prevActualLen = -1
    $maxAttempts = if ($effectiveText.Length -gt 2000) { 12 } else { 8 }
    for ($attempt = 0; $attempt -lt $maxAttempts; $attempt++) {
      if ($attempt -eq 0) { Start-Sleep -Milliseconds 90 }
      $lastState = Read-MessageInputState
      if (Test-PromptMatchesComposer $effectiveText $lastState) {
        $verified = $true
        break
      }
      $curActualLen = if ($null -ne $lastState -and $null -ne $lastState.text) { ([string]$lastState.text).Length } else { 0 }
      $stillGrowing = ($prevActualLen -ge 0 -and $curActualLen -gt $prevActualLen)
      $prevActualLen = $curActualLen
      if (-not $stillGrowing -and ($attempt -eq 2 -or $attempt -eq 5 -or $attempt -eq 8)) {
        # Retry write with fresh handles & confirmed foreground clipboard paste
        $lastSetRes = Set-ComposerText $effectiveText $true -1 -1 $true ($attempt -ge 5)
      }
      Start-Sleep -Milliseconds $(if ($effectiveText.Length -gt 2000) { 200 } else { 140 })
    }
    if (-not $verified) {
      $actualStr = if ($null -ne $lastState -and $null -ne $lastState.text) { [string]$lastState.text } else { "" }
      $actualLen = $actualStr.Length
      $fgNow = ([AgyBridgeWin32]::GetForegroundWindow() -eq $script:cachedHwnd)
      return @{
        ok = $false
        verified = $false
        error = "verify_mismatch"
        expectedLength = $effectiveText.Length
        actualLength = $actualLen
        actualPreview = $actualStr.Substring(0, [Math]::Min(40, $actualLen))
        fgOk = $fgNow
        setMethod = if ($null -ne $lastSetRes) { [string]$lastSetRes.method } else { "" }
        setFgOk = if ($null -ne $lastSetRes -and $null -ne $lastSetRes.fgOk) { [bool]$lastSetRes.fgOk } else { $null }
        attachedCount = $attachedCount
      }
    }
  }

  # 4. Trigger Send / Enter ONLY AFTER 100% verification succeeds!
  try {
    if ([AgyBridgeWin32]::IsIconic($script:cachedHwnd)) {
      [AgyBridgeWin32]::ShowWindowAsync($script:cachedHwnd, 9) | Out-Null
      Start-Sleep -Milliseconds 120
    }
    [AgyBridgeWin32]::SetForegroundWindow($script:cachedHwnd) | Out-Null
    $fgWait = (Get-NowMs) + 350
    while ([AgyBridgeWin32]::GetForegroundWindow() -ne $script:cachedHwnd -and (Get-NowMs) -lt $fgWait) {
      Start-Sleep -Milliseconds 25
      [AgyBridgeWin32]::SetForegroundWindow($script:cachedHwnd) | Out-Null
    }
    try { $script:msgInput.SetFocus() } catch {}
    Start-Sleep -Milliseconds 90

    $invokeSend = {
      param([bool]$preferMouseClick = $false)
      $clicked = $false
      try {
        $btnCond = New-Object System.Windows.Automation.PropertyCondition(
          [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
          [System.Windows.Automation.ControlType]::Button
        )
        $btns = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $btnCond)
        foreach ($b in $btns) {
          $nm = [string]$b.Current.Name
          if ($nm -match '^Send(\s|$|\()' -and $b.Current.IsEnabled) {
            if (-not $preferMouseClick) {
              $inv = $null
              if ($b.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$inv)) {
                $inv.Invoke()
                $clicked = $true
                break
              }
            }
            $br = $b.Current.BoundingRectangle
            if ($br.Width -gt 0 -and $br.Height -gt 0 -and -not $b.Current.IsOffscreen) {
              $cx = [int][Math]::Round($br.Left + $br.Width / 2.0)
              $cy = [int][Math]::Round($br.Top + $br.Height / 2.0)
              [AgyBridgeWin32]::ClickAt($cx, $cy, $true)
              $clicked = $true
              break
            }
          }
        }
      } catch {}
      if (-not $clicked) {
        [System.Windows.Forms.SendKeys]::SendWait("{ENTER}")
      }
      return $clicked
    }

    $null = & $invokeSend $false

    # Confirm composer drained/submitted (retry with physical mouse click + ENTER if still populated!)
    $cleared = $false
    for ($c = 0; $c -lt 10; $c++) {
      Start-Sleep -Milliseconds 100
      $afterState = Read-MessageInputState
      if ($null -eq $afterState -or ([string]$afterState.text).Trim().Length -eq 0) {
        $cleared = $true
        break
      }
      if ($c -eq 3) {
        $null = & $invokeSend $true
      } elseif ($c -eq 6) {
        try { $script:msgInput.SetFocus() } catch {}
        Start-Sleep -Milliseconds 40
        [System.Windows.Forms.SendKeys]::SendWait("{ENTER}")
      }
    }
    return @{
      ok = $true
      verified = $true
      cleared = $cleared
      verifiedLength = $effectiveText.Length
      attachedCount = $attachedCount
      method = "desktop_uia_verified_submit"
      windowTitle = $script:cachedTitle
      pid = $script:cachedPid
    }
  } catch {
    return @{ ok = $false; error = $_.Exception.Message; attachedCount = $attachedCount }
  }
}

function Select-ConversationInSidebar([string]$title, [string]$conversationId = "") {
  if ((-not $title -or $title.Length -lt 2) -and (-not $conversationId -or $conversationId.Length -lt 6)) {
    return @{ ok = $false; error = "short_title_or_id" }
  }
  if (-not (Refresh-AgentHandles $true)) { return @{ ok = $false; error = "native_window_not_found" } }
  try {
    $cleanId = ([string]$conversationId) -replace '^native-', ''
    $linkCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Hyperlink
    )
    $links = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $linkCond)
    if ($cleanId -and $cleanId.Length -ge 8) {
      foreach ($el in $links) {
        $vp = $null
        if ($el.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$vp)) {
          $href = [string]$vp.Current.Value
          if ($href -and $href.IndexOf("/c/$cleanId", [StringComparison]::OrdinalIgnoreCase) -ge 0) {
            $inv = $null
            if ($el.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$inv)) {
              $inv.Invoke()
              return @{ ok = $true; matched = [string]$el.Current.Name; by = "conversationId" }
            }
          }
        }
      }
    }
    if ($title -and $title.Length -ge 2) {
      foreach ($el in $links) {
        $nm = [string]$el.Current.Name
        if ($nm -and $nm.IndexOf($title, [StringComparison]::OrdinalIgnoreCase) -ge 0) {
          $inv = $null
          if ($el.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$inv)) {
            $inv.Invoke()
            return @{ ok = $true; matched = $nm; by = "title" }
          }
        }
      }
    }
  } catch {}
  return @{ ok = $false; error = "conversation_not_found" }
}

function Invoke-NewConversation {
  if (-not (Refresh-AgentHandles $true)) { return @{ ok = $false; error = "native_window_not_found" } }
  try {
    $linkCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Hyperlink
    )
    $links = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $linkCond)
    foreach ($el in $links) {
      if (([string]$el.Current.Name).Trim() -ieq "New Conversation") {
        $inv = $null
        if ($el.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$inv)) {
          $inv.Invoke()
          return @{ ok = $true; invoked = "New Conversation" }
        }
      }
    }
  } catch {
    return @{ ok = $false; error = $_.Exception.Message }
  }
  return @{ ok = $false; error = "new_conversation_button_not_found" }
}

function Find-AndHoverOrClickMenuItem([System.Windows.Automation.AutomationElement]$searchRoot, [string]$needle, [bool]$exactMatch = $false, [bool]$hoverOnly = $false) {
  $cond = New-Object System.Windows.Automation.OrCondition(
    (New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::ControlTypeProperty, [System.Windows.Automation.ControlType]::MenuItem)),
    (New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::ControlTypeProperty, [System.Windows.Automation.ControlType]::Button)),
    (New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::ControlTypeProperty, [System.Windows.Automation.ControlType]::ListItem)),
    (New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::ControlTypeProperty, [System.Windows.Automation.ControlType]::Text))
  )
  $els = $searchRoot.FindAll([System.Windows.Automation.TreeScope]::Descendants, $cond)
  $best = $null
  foreach ($el in $els) {
    $r = $el.Current.BoundingRectangle
    if ($r.Width -le 0 -or $r.Height -le 0) { continue }
    $nm = ([string]$el.Current.Name).Trim()
    if (-not $nm -or $nm.StartsWith("Select model, current:")) { continue }
    $matched = if ($exactMatch) {
      ($nm -ieq $needle) -or ($needle -ieq "Extra High" -and ($nm -ieq "Extra" -or $nm -ieq "Extra High"))
    } else {
      $nm.IndexOf($needle, [StringComparison]::OrdinalIgnoreCase) -ge 0
    }
    if (-not $matched) { continue }
    # Prefer MenuItem / Button over plain Text
    $ct = $el.Current.ControlType.ProgrammaticName
    if ($null -eq $best -or $ct -match 'MenuItem|Button') {
      $best = [PSCustomObject]@{ el = $el; r = $r; nm = $nm; ct = $ct }
      if ($ct -match 'MenuItem') { break }
    }
  }
  if ($null -eq $best) { return $null }
  $cx = [int][Math]::Round($best.r.Left + ($best.r.Width / 2))
  $cy = [int][Math]::Round($best.r.Top + ($best.r.Height / 2))
  if ($hoverOnly) {
    if ($cx -gt 0 -and $cy -gt 0) {
      [AgyBridgeWin32]::SetCursorPos($cx, $cy) | Out-Null
    }
    try {
      $exp = $null
      if ($best.el.TryGetCurrentPattern([System.Windows.Automation.ExpandCollapsePattern]::Pattern, [ref]$exp)) {
        $exp.Expand()
      }
    } catch {}
    return $best.nm
  }
  try {
    $inv = $null
    if ($best.el.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$inv)) {
      $inv.Invoke()
      return $best.nm
    }
  } catch {}
  if ($cx -gt 0 -and $cy -gt 0) {
    [AgyBridgeWin32]::ClickAt($cx, $cy, $true)
    return $best.nm
  }
  return $null
}

function Select-ModelInUi([string]$modelName, [string]$effortLabel, [string]$subModelName = "") {
  if (-not $modelName) { return @{ ok = $false; error = "empty_model" } }
  if (-not (Refresh-AgentHandles $true)) { return @{ ok = $false; error = "native_window_not_found" } }
  try {
    if ([AgyBridgeWin32]::IsIconic($script:cachedHwnd)) {
      [AgyBridgeWin32]::ShowWindowAsync($script:cachedHwnd, 9) | Out-Null
      Start-Sleep -Milliseconds 120
    }
    [AgyBridgeWin32]::SetForegroundWindow($script:cachedHwnd) | Out-Null
    Start-Sleep -Milliseconds 60

    $btnCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Button
    )
    $btns = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $btnCond)
    $modelBtn = $null
    foreach ($b in $btns) {
      if (([string]$b.Current.Name).StartsWith("Select model, current:")) { $modelBtn = $b; break }
    }
    if (-not $modelBtn) { return @{ ok = $false; error = "model_button_not_found" } }
    $curBtnName = [string]$modelBtn.Current.Name
    if ($subModelName) {
      if ($curBtnName -match 'Orchestrator' -and $curBtnName.IndexOf($subModelName, [StringComparison]::OrdinalIgnoreCase) -ge 0 -and
          (-not $effortLabel -or $curBtnName.IndexOf($effortLabel, [StringComparison]::OrdinalIgnoreCase) -ge 0)) {
        return @{ ok = $true; alreadySelected = $true; modelText = $curBtnName }
      }
    } elseif ($curBtnName.IndexOf("$modelName $effortLabel", [StringComparison]::OrdinalIgnoreCase) -ge 0 -and $curBtnName -notmatch 'Orchestrator') {
      return @{ ok = $true; alreadySelected = $true; modelText = $curBtnName }
    }

    # Open the Model dropdown
    $opened = $false
    try {
      $exp = $null
      if ($modelBtn.TryGetCurrentPattern([System.Windows.Automation.ExpandCollapsePattern]::Pattern, [ref]$exp)) {
        $exp.Expand()
        $opened = $true
      }
    } catch {}
    if (-not $opened) {
      try {
        $inv = $null
        if ($modelBtn.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$inv)) {
          $inv.Invoke()
          $opened = $true
        }
      } catch {}
    }
    if (-not $opened) {
      $br = $modelBtn.Current.BoundingRectangle
      [AgyBridgeWin32]::ClickAt([int]($br.Left + $br.Width / 2), [int]($br.Top + $br.Height / 2), $true)
    }
    Start-Sleep -Milliseconds 220

    # Search WHOLE Antigravity window ($winRoot) because base-ui renders floating popovers as portals outside $agentDoc!
    $winRoot = [System.Windows.Automation.AutomationElement]::FromHandle($script:cachedHwnd)
    $pickedModel = $null

    if ($modelName -ieq "Orchestrator" -and $subModelName) {
      $null = Find-AndHoverOrClickMenuItem $winRoot "Orchestrator" $false $true
      Start-Sleep -Milliseconds 220
      $null = Find-AndHoverOrClickMenuItem $winRoot $subModelName $false $true
      Start-Sleep -Milliseconds 220
      if ($effortLabel) {
        $pickedModel = Find-AndHoverOrClickMenuItem $winRoot $effortLabel $true $false
      }
    } elseif ($effortLabel) {
      # Hover/expand model row first to open the Thinking effort submenu, then click exact effort!
      $hovered = Find-AndHoverOrClickMenuItem $winRoot $modelName $false $true
      if ($null -ne $hovered) {
        Start-Sleep -Milliseconds 220
        $pickedEffort = Find-AndHoverOrClickMenuItem $winRoot $effortLabel $true $false
        if ($null -ne $pickedEffort) {
          $pickedModel = "$hovered->$pickedEffort"
        } else {
          $pickedModel = Find-AndHoverOrClickMenuItem $winRoot $modelName $false $false
        }
      }
    } else {
      $pickedModel = Find-AndHoverOrClickMenuItem $winRoot $modelName $false $false
    }

    Start-Sleep -Milliseconds 180
    # Verify actual model button text after switching
    $afterBtns = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $btnCond)
    $afterName = ""
    foreach ($ab in $afterBtns) {
      $anm = [string]$ab.Current.Name
      if ($anm.StartsWith("Select model, current:")) { $afterName = $anm; break }
    }
    return @{ ok = ($null -ne $pickedModel); picked = $pickedModel; modelText = $afterName }
  } catch {
    return @{ ok = $false; error = $_.Exception.Message }
  }
}

function Select-PermissionInUi([string]$preset) {
  if (-not (Refresh-AgentHandles $true)) { return @{ ok = $false; error = "native_window_not_found" } }
  $wantTurbo = ($preset -ieq "TURBO" -or $preset -ieq "auto")
  try {
    $btnCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Button
    )
    $btns = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $btnCond)
    $permBtn = $null
    foreach ($b in $btns) {
      if (([string]$b.Current.Name).StartsWith("Agent permissions preset:")) { $permBtn = $b; break }
    }
    if (-not $permBtn) { return @{ ok = $false; error = "perm_button_not_found" } }
    $curName = [string]$permBtn.Current.Name
    if ($wantTurbo -and $curName -match 'Turbo') { return @{ ok = $true; alreadySelected = $true } }
    if (-not $wantTurbo -and $curName -notmatch 'Turbo') { return @{ ok = $true; alreadySelected = $true } }
    $exp = $null
    if ($permBtn.TryGetCurrentPattern([System.Windows.Automation.ExpandCollapsePattern]::Pattern, [ref]$exp)) {
      $exp.Expand()
    }
    Start-Sleep -Milliseconds 160
    $targetWord = if ($wantTurbo) { "Turbo" } else { "Review" }
    $all = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, [System.Windows.Automation.Condition]::TrueCondition)
    foreach ($el in $all) {
      $nm = [string]$el.Current.Name
      if ($nm -and ($nm -match $targetWord) -and -not $nm.StartsWith("Agent permissions preset:")) {
        $inv = $null
        if ($el.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$inv)) {
          $inv.Invoke()
          return @{ ok = $true; matched = $nm }
        }
      }
    }
  } catch {}
  return @{ ok = $false; error = "perm_option_not_found" }
}

function Invoke-ReviewChangesButton([string]$action) {
  if (-not (Refresh-AgentHandles $true)) { return @{ ok = $false; error = "native_window_not_found" } }
  $pattern = switch ($action) {
    "accept_all" { '^Accept all\b|^Accept$' }
    "reject_all" { '^Reject all\b|^Reject$' }
    "open_review" { '^Review$' }
    default { '^Accept all\b' }
  }
  try {
    $btnCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Button
    )
    $btns = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $btnCond)
    foreach ($b in $btns) {
      $nm = ([string]$b.Current.Name).Trim()
      if ($nm -match $pattern) {
        $inv = $null
        if ($b.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$inv)) {
          $inv.Invoke()
          return @{ ok = $true; invoked = $nm }
        }
      }
    }
  } catch {
    return @{ ok = $false; error = $_.Exception.Message }
  }
  return @{ ok = $false; error = "button_not_found:$action" }
}

function Get-ComposerBounds {
  $docRect = $script:agentDoc.Current.BoundingRectangle
  $left = if ($docRect.Width -gt 0) { $docRect.Left + 400 } else { 400 }
  $width = if ($docRect.Width -gt 400) { $docRect.Width - 400 } else { 800 }
  $top = 99999
  if ($script:msgInput -ne $null) {
    try {
      $mr = $script:msgInput.Current.BoundingRectangle
      if ($mr.Width -gt 100 -and $mr.Top -gt 0) {
        $left = $mr.Left
        $width = $mr.Width
        $top = [int][Math]::Round($mr.Top)
      }
    } catch {}
  }
  return @{ left = $left; right = ($left + $width); width = $width; top = $top }
}

function Find-QueuedItemsInfo {
  $bounds = Get-ComposerBounds
  $minX = $bounds.left - 16
  $maxX = $bounds.right + 28
  $composerTop = $bounds.top
  $queuedHeaderY = -1
  $queuedCandidates = @()

  $txtCond = New-Object System.Windows.Automation.PropertyCondition(
    [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
    [System.Windows.Automation.ControlType]::Text
  )
  $txts = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $txtCond)
  foreach ($t in $txts) {
    $tr = $t.Current.BoundingRectangle
    if ($tr.Width -le 0 -or $tr.Height -le 0 -or $tr.Left -lt $minX -or $tr.Left -gt $maxX) { continue }
    $y = [int][Math]::Round($tr.Top)
    $cy = [int][Math]::Round($tr.Top + ($tr.Height / 2))
    if ($y -ge $composerTop) { continue }
    $nm = ([string]$t.Current.Name).Trim()
    if (-not $nm) { continue }
    if ($nm -match '^Queued\s+Messages(\s+\d+)?$' -or
        $nm -match '^Sends after agent finishes working' -or
        $nm -match '^Waiting on \d+ background task') {
      if ($queuedHeaderY -lt 0 -or $y -lt $queuedHeaderY) { $queuedHeaderY = $y }
      continue
    }
    $queuedCandidates += [PSCustomObject]@{ y = $y; cy = $cy; x = [int]$tr.Left; h = [int]$tr.Height; text = $nm }
  }

  # Fallback: if header wasn't exposed as ControlType.Text, scan Name on Group/ListItem/Button
  if ($queuedHeaderY -lt 0) {
    $orCond = New-Object System.Windows.Automation.OrCondition(
      (New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::ControlTypeProperty, [System.Windows.Automation.ControlType]::Group)),
      (New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::ControlTypeProperty, [System.Windows.Automation.ControlType]::ListItem)),
      (New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::ControlTypeProperty, [System.Windows.Automation.ControlType]::Button))
    )
    $nodes = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $orCond)
    foreach ($n in $nodes) {
      $nr = $n.Current.BoundingRectangle
      if ($nr.Width -le 0 -or $nr.Height -le 0 -or $nr.Left -lt $minX -or $nr.Left -gt $maxX -or $nr.Top -ge $composerTop) { continue }
      $nm = ([string]$n.Current.Name).Trim()
      if ($nm -match 'Queued\s+Messages|Sends after agent finishes working|Waiting on \d+ background task') {
        $y = [int][Math]::Round($nr.Top)
        if ($queuedHeaderY -lt 0 -or $y -lt $queuedHeaderY) { $queuedHeaderY = $y }
      }
    }
  }

  $items = @()
  if ($queuedHeaderY -gt 0) {
    $items = @($queuedCandidates | Where-Object {
      $_.y -gt ($queuedHeaderY + 8) -and
      $_.y -lt ($composerTop - 4) -and
      ($_.text -notmatch '^(\d+|Queued\s+Messages(\s+\d+)?|Sends after agent finishes working.*|Waiting on \d+ background task.*|This conversation is in a different workspace\.?)$')
    } | Sort-Object -Property y)
  }
  return @{
    bounds = $bounds
    headerY = $queuedHeaderY
    items = $items
  }
}

function Find-QueuedActionRowButtons([int]$queuedHeaderY, [int]$composerTop, [double]$minX, [double]$maxX) {
  $btnCond = New-Object System.Windows.Automation.PropertyCondition(
    [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
    [System.Windows.Automation.ControlType]::Button
  )
  $btns = $script:agentDoc.FindAll([System.Windows.Automation.TreeScope]::Descendants, $btnCond)
  $cardBtns = @()
  foreach ($b in $btns) {
    $br = $b.Current.BoundingRectangle
    if ($br.Width -le 0 -or $br.Height -le 0 -or $br.Left -lt $minX -or $br.Right -gt $maxX) { continue }
    # Allow up to 56px for 125%-200% DPI scaling
    if ($br.Width -gt 56 -or $br.Height -gt 56) { continue }
    if ($br.Top -ge ($composerTop - 2)) { continue }
    if ($queuedHeaderY -gt 0 -and $br.Top -le ($queuedHeaderY + 12)) { continue }
    $nm = ([string]$b.Current.Name).Trim()
    $ht = ([string]$b.Current.HelpText).Trim()
    if ($nm -match 'Collapse|Expand|Workspace|Add Context|Record voice|Cancel|Stop|Select model|permissions') { continue }
    $cardBtns += [PSCustomObject]@{
      el = $b
      x = [int][Math]::Round($br.Left)
      y = [int][Math]::Round($br.Top)
      cx = [int][Math]::Round($br.Left + ($br.Width / 2))
      cy = [int][Math]::Round($br.Top + ($br.Height / 2))
      w = [int][Math]::Round($br.Width)
      h = [int][Math]::Round($br.Height)
      name = $nm
      help = $ht
    }
  }
  # Group buttons into horizontal rows (within 18px vertically), sorted top-to-bottom
  $rows = @()
  foreach ($cb in ($cardBtns | Sort-Object -Property y, x)) {
    $placed = $false
    foreach ($r in $rows) {
      if ([Math]::Abs($cb.cy - $r.cy) -le 18) {
        $r.btns += $cb
        $placed = $true
        break
      }
    }
    if (-not $placed) {
      $rows += [PSCustomObject]@{ y = $cb.y; cy = $cb.cy; btns = @($cb) }
    }
  }
  return $rows
}

function Invoke-ButtonRobust($btnObj, [string]$expectedLabel = "") {
  if ($null -eq $btnObj -or $null -eq $btnObj.el) { return @{ ok = $false; method = "none" } }
  $el = $btnObj.el
  # Strategy 1: UIA InvokePattern
  try {
    $inv = $null
    if ($el.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$inv)) {
      $inv.Invoke()
      return @{ ok = $true; method = "invoke" }
    }
  } catch {}
  # Strategy 2: UIA ExpandCollapsePattern (some base-ui buttons expose this)
  try {
    $ec = $null
    if ($el.TryGetCurrentPattern([System.Windows.Automation.ExpandCollapsePattern]::Pattern, [ref]$ec)) {
      $ec.Expand()
      return @{ ok = $true; method = "expand" }
    }
  } catch {}
  # Strategy 3: Physical Win32 left click at exact screen center
  try {
    if ($btnObj.cx -gt 0 -and $btnObj.cy -gt 0) {
      [AgyBridgeWin32]::ClickAt($btnObj.cx, $btnObj.cy, $true)
      return @{ ok = $true; method = "win32_click" }
    }
  } catch {}
  return @{ ok = $false; method = "failed" }
}

function Pick-QueuedRowButton($rows, [int]$index, [int]$targetTextCy, [string]$pattern, [string]$action) {
  if ($null -eq $rows -or $rows.Count -eq 0) { return $null }
  # Prefer rows that actually hold multiple action buttons (filters out 1-button collapse chevron!)
  $multiRows = @($rows | Where-Object { $_.btns.Count -ge 2 })
  $pool = if ($multiRows.Count -gt 0) { $multiRows } else { @($rows) }

  $pickedRow = $null
  if ($targetTextCy -gt 0) {
    $near = $pool | Sort-Object -Property { [Math]::Abs($_.cy - $targetTextCy) } | Select-Object -First 1
    if ($null -ne $near -and [Math]::Abs($near.cy - $targetTextCy) -le 48) {
      $pickedRow = $near
    }
  }
  if ($null -eq $pickedRow) {
    $trioRows = @($pool | Where-Object { $_.btns.Count -ge 3 })
    $finalPool = if ($trioRows.Count -gt 0) { $trioRows } else { $pool }
    $pickedRow = $finalPool[[Math]::Min($index, $finalPool.Count - 1)]
  }
  $rowBtns = @($pickedRow.btns | Sort-Object -Property x)

  # 1. Exact accessible Name / HelpText match
  foreach ($rb in $rowBtns) {
    $label = "$($rb.name) $($rb.help)".Trim()
    if ($label -and $label -match $pattern) {
      return @{ btn = $rb; label = "name:$($rb.name)"; rowCount = $pool.Count; btnCount = $rowBtns.Count }
    }
  }
  # 2. Positional fallback for Antigravity Zin right-side icon trio: [→ Send now] [✎ Edit] [🗑 Delete]
  if ($rowBtns.Count -ge 3) {
    $rightThree = @($rowBtns | Select-Object -Last 3)
    $slot = switch ($action) {
      "send_now" { 0 }
      "edit" { 1 }
      "delete" { 2 }
      default { 2 }
    }
    $chosen = $rightThree[$slot]
    return @{ btn = $chosen; label = "slot_$slot($($chosen.name))"; rowCount = $pool.Count; btnCount = $rowBtns.Count }
  }
  return $null
}

function Invoke-QueuedMessageAction([string]$action, [int]$index = 0, [string]$targetText = "") {
  if (-not (Refresh-AgentHandles $true)) { return @{ ok = $false; error = "native_window_not_found" } }
  $pattern = switch ($action) {
    "send_now" { 'Send now|Send immediately|Send queued|Steer|Run now|Force|Gửi ngay' }
    "edit" { 'Edit|Modify|Chỉnh sửa|Sửa' }
    "delete" { 'Delete|Remove|Trash|Discard|Clear|Xóa|Gỡ' }
    default { 'Delete|Remove|Trash|Discard' }
  }
  try {
    # Ensure Antigravity Zin is visible & focused so Electron/React processes hover + click properly
    if ([AgyBridgeWin32]::IsIconic($script:cachedHwnd)) {
      [AgyBridgeWin32]::ShowWindowAsync($script:cachedHwnd, 9) | Out-Null
      Start-Sleep -Milliseconds 120
    }
    [AgyBridgeWin32]::SetForegroundWindow($script:cachedHwnd) | Out-Null
    Start-Sleep -Milliseconds 40

    $info = Find-QueuedItemsInfo
    $bounds = $info.bounds
    $minX = $bounds.left - 16
    $maxX = $bounds.right + 28
    $composerTop = $bounds.top
    $queuedHeaderY = $info.headerY
    $items = @($info.items)
    $beforeCount = $items.Count

    # Match exact queued row by text first (immune to index drift!)
    $targetItem = $null
    $normTarget = ($targetText -replace '\s+', ' ').Trim()
    if ($normTarget.Length -gt 0 -and $items.Count -gt 0) {
      foreach ($it in $items) {
        $normIt = ($it.text -replace '\s+', ' ').Trim()
        if ($normIt -eq $normTarget -or $normIt.StartsWith($normTarget) -or $normTarget.StartsWith($normIt)) {
          $targetItem = $it
          break
        }
      }
    }
    if ($null -eq $targetItem -and $items.Count -gt 0) {
      $targetItem = $items[[Math]::Min($index, $items.Count - 1)]
    }
    $targetTextCy = if ($null -ne $targetItem) { [int]$targetItem.cy } else { -1 }
    $effectiveText = if ($normTarget.Length -gt 0) { $targetText } elseif ($null -ne $targetItem) { $targetItem.text } else { "" }

    # Hover over the target queued row so any hover-revealed [→] [✎] [🗑] buttons mount with real rects!
    $hoverY = if ($targetTextCy -gt 0) { $targetTextCy } elseif ($queuedHeaderY -gt 0) { $queuedHeaderY + 34 } else { $composerTop - 32 }
    $hoverX = [int][Math]::Round($bounds.right - 90)
    if ($hoverX -gt 0 -and $hoverY -gt 0) {
      [AgyBridgeWin32]::SetCursorPos($hoverX, $hoverY) | Out-Null
      Start-Sleep -Milliseconds 85
    }

    $rows = Find-QueuedActionRowButtons $queuedHeaderY $composerTop $minX $maxX
    $picked = Pick-QueuedRowButton $rows $index $targetTextCy $pattern $action

    # Build lightweight diagnostics string if we need to inspect later
    $diagBtns = ($rows | ForEach-Object {
      $bStr = ($_.btns | ForEach-Object { "$($_.name)@$($_.cx),$($_.cy)($($_.w)x$($_.h))" }) -join '|'
      "row@$($_.cy):[$bStr]"
    }) -join '; '
    $diag = "hdrY=$queuedHeaderY compTop=$composerTop before=$beforeCount tgtCy=$targetTextCy rows=$($rows.Count) $diagBtns"

    $invokedName = ""
    $retracted = $false
    $afterCount = $beforeCount

    if ($null -ne $picked) {
      $btnObj = $picked.btn
      $invRes = Invoke-ButtonRobust $btnObj $pattern
      $invokedName = "$($picked.label):$($invRes.method)"
      Start-Sleep -Milliseconds 160

      $afterInfo = Find-QueuedItemsInfo
      $afterCount = $afterInfo.items.Count
      if ($beforeCount -eq 0 -or $afterCount -lt $beforeCount) {
        $retracted = $true
      }

      # If UIA Invoke didn't actually retract the item, retry with a physical Win32 left click!
      if (-not $retracted -and $invRes.method -ne "win32_click" -and $btnObj.cx -gt 0 -and $btnObj.cy -gt 0) {
        [AgyBridgeWin32]::ClickAt($btnObj.cx, $btnObj.cy, $true)
        $invokedName = "$invokedName+win32_click"
        Start-Sleep -Milliseconds 200
        $afterInfo = Find-QueuedItemsInfo
        $afterCount = $afterInfo.items.Count
        if ($afterCount -lt $beforeCount) { $retracted = $true }
      }

      # Extra guarantee for Edit: if Antigravity Zin STILL kept the queued item, delete it and restore text into Zin composer!
      if ($action -eq "edit" -and -not $retracted -and $beforeCount -gt 0) {
        $delRows = Find-QueuedActionRowButtons $queuedHeaderY $composerTop $minX $maxX
        $delPick = Pick-QueuedRowButton $delRows $index $targetTextCy 'Delete|Remove|Trash|Discard|Clear|Xóa|Gỡ' "delete"
        if ($null -ne $delPick) {
          $dRes = Invoke-ButtonRobust $delPick.btn "delete"
          Start-Sleep -Milliseconds 160
          $afterInfo = Find-QueuedItemsInfo
          $afterCount = $afterInfo.items.Count
          if ($afterCount -ge $beforeCount -and $dRes.method -ne "win32_click" -and $delPick.btn.cx -gt 0) {
            [AgyBridgeWin32]::ClickAt($delPick.btn.cx, $delPick.btn.cy, $true)
            Start-Sleep -Milliseconds 180
            $afterInfo = Find-QueuedItemsInfo
            $afterCount = $afterInfo.items.Count
          }
          if ($afterCount -lt $beforeCount) {
            $retracted = $true
            $invokedName = "$invokedName+delete_fallback"
            if ($effectiveText.Length -gt 0) {
              $null = Set-ComposerText $effectiveText $true $effectiveText.Length $effectiveText.Length $false $false
              $invokedName = "$invokedName+restore_draft"
            }
          }
        }
      }

      return @{
        ok = $retracted
        retracted = $retracted
        invoked = $invokedName
        beforeCount = $beforeCount
        afterCount = $afterCount
        diag = $diag
        error = if ($retracted) { $null } else { "queued_item_not_retracted:$action" }
      }
    }

    return @{
      ok = $false
      retracted = $false
      beforeCount = $beforeCount
      afterCount = $afterCount
      diag = $diag
      error = "queued_action_not_found:$action"
    }
  } catch {
    return @{ ok = $false; retracted = $false; error = $_.Exception.Message }
  }
}

function Find-VisibleOnboardingDialog($winEl) {
  try {
    $wr = $winEl.Current.BoundingRectangle
    if ($wr.Width -lt 200 -or $wr.Height -lt 200) { return $null }

    $headingCond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::NameProperty,
      "Before you get started"
    )
    $headings = $winEl.FindAll([System.Windows.Automation.TreeScope]::Descendants, $headingCond)
    if ($headings.Count -eq 0) { return $null }

    $visibleHeading = $null
    $hr = [System.Windows.Rect]::Empty
    foreach ($h in $headings) {
      if ($h.Current.IsOffscreen) { continue }
      $r = $h.Current.BoundingRectangle
      if ($r.Width -lt 40 -or $r.Height -lt 10) { continue }
      if ($r.Top -lt ($wr.Top - 5) -or $r.Bottom -gt ($wr.Bottom + 5)) { continue }
      if ($r.Left -lt ($wr.Left - 5) -or $r.Right -gt ($wr.Right + 5)) { continue }
      $visibleHeading = $h
      $hr = $r
      break
    }
    if ($null -eq $visibleHeading) { return $null }

    # Confirm a REAL modal onboarding dialog (NOT a chat message!) by requiring a distinctive visible body marker below the heading
    $markerNames = @(
      "A few things to know and two settings to review.",
      "Customize your setup",
      "Know the security risks",
      "Verify agent actions",
      "Help us improve Antigravity"
    )
    $hasMarker = $false
    foreach ($mn in $markerNames) {
      $mc = New-Object System.Windows.Automation.PropertyCondition(
        [System.Windows.Automation.AutomationElement]::NameProperty,
        $mn
      )
      $ms = $winEl.FindAll([System.Windows.Automation.TreeScope]::Descendants, $mc)
      foreach ($m in $ms) {
        if ($m.Current.IsOffscreen) { continue }
        $mr = $m.Current.BoundingRectangle
        if ($mr.Width -lt 20 -or $mr.Height -lt 8) { continue }
        if ($mr.Top -gt ($hr.Top + 10) -and $mr.Top -lt ($hr.Top + 720) -and [Math]::Abs($mr.Left - $hr.Left) -lt 220) {
          $hasMarker = $true
          break
        }
      }
      if ($hasMarker) { break }
    }
    if (-not $hasMarker) { return $null }

    # Locate the visible, enabled "Continue" button strictly below the heading
    $btnType = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
      [System.Windows.Automation.ControlType]::Button
    )
    $contName = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::NameProperty,
      "Continue"
    )
    $btnCond = New-Object System.Windows.Automation.AndCondition($btnType, $contName)
    $btnHits = $winEl.FindAll([System.Windows.Automation.TreeScope]::Descendants, $btnCond)
    $targetBtn = $null
    $bestY = -1
    foreach ($b in $btnHits) {
      if ($b.Current.IsOffscreen -or -not $b.Current.IsEnabled) { continue }
      $br = $b.Current.BoundingRectangle
      if ($br.Width -lt 30 -or $br.Height -lt 16) { continue }
      if ($br.Top -gt ($hr.Top + 150) -and $br.Top -lt ($hr.Top + 980) -and $br.Left -ge ($hr.Left - 80) -and $br.Left -lt ($hr.Left + 1000)) {
        if ($br.Top -gt $bestY) {
          $bestY = $br.Top
          $targetBtn = $b
        }
      }
    }

    # Fallback: "Continue" text node inside a clickable parent button/pane
    if ($null -eq $targetBtn) {
      $allCont = $winEl.FindAll([System.Windows.Automation.TreeScope]::Descendants, $contName)
      $walker = [System.Windows.Automation.TreeWalker]::RawViewWalker
      foreach ($el in $allCont) {
        if ($el.Current.IsOffscreen -or -not $el.Current.IsEnabled) { continue }
        $er = $el.Current.BoundingRectangle
        if ($er.Width -lt 20 -or $er.Height -lt 10) { continue }
        if ($er.Top -le ($hr.Top + 150) -or $er.Top -ge ($hr.Top + 980) -or $er.Left -lt ($hr.Left - 80) -or $er.Left -ge ($hr.Left + 1000)) { continue }
        $cand = $el
        $p = $walker.GetParent($el)
        for ($depth = 0; $depth -lt 3 -and $null -ne $p; $depth++) {
          if ($p.Current.ControlType -eq [System.Windows.Automation.ControlType]::Button) {
            $cand = $p
            break
          }
          $p = $walker.GetParent($p)
        }
        $targetBtn = $cand
        break
      }
    }

    if ($null -eq $targetBtn) { return $null }
    return @{
      heading = $visibleHeading
      button = $targetBtn
      windowTitle = [string]$winEl.Current.Name
      hwnd = [IntPtr]$winEl.Current.NativeWindowHandle
    }
  } catch {
    return $null
  }
}

function Try-DismissOnboardingDialog {
  try {
    $agyPids = @{}
    Get-Process | Where-Object { $_.ProcessName -match '^Antigravity( IDE)?$' } | ForEach-Object {
      $agyPids[[int]$_.Id] = $true
    }
    if ($agyPids.Count -eq 0) { return @{ ok = $false; found = $false } }

    $root = [System.Windows.Automation.AutomationElement]::RootElement
    $wins = $root.FindAll([System.Windows.Automation.TreeScope]::Children, [System.Windows.Automation.Condition]::TrueCondition)
    foreach ($w in $wins) {
      $wpid = 0
      try { $wpid = [int]$w.Current.ProcessId } catch { continue }
      if (-not $agyPids.ContainsKey($wpid)) { continue }
      $found = Find-VisibleOnboardingDialog $w
      if ($null -eq $found) { continue }

      $btn = $found.button
      $hwnd = $found.hwnd
      $wTitle = $found.windowTitle

      # Tier 1: Silent UIA InvokePattern (zero focus steal)
      try {
        $inv = $null
        if ($btn.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$inv)) {
          $inv.Invoke()
          Start-Sleep -Milliseconds 350
          if ($null -eq (Find-VisibleOnboardingDialog $w)) {
            return @{ ok = $true; found = $true; method = "invoke"; windowTitle = $wTitle }
          }
        }
      } catch {}

      # Tier 2: Foreground window + DPI-aware physical click on button center (restores cursor!)
      try {
        if ($hwnd -ne [IntPtr]::Zero) {
          if ([AgyBridgeWin32]::IsIconic($hwnd)) {
            $null = [AgyBridgeWin32]::ShowWindowAsync($hwnd, 9)
            Start-Sleep -Milliseconds 180
          }
          $null = [AgyBridgeWin32]::SetForegroundWindow($hwnd)
          Start-Sleep -Milliseconds 140
        }
        $br = $btn.Current.BoundingRectangle
        if ($br.Width -gt 0 -and $br.Height -gt 0) {
          $cx = [int][Math]::Round($br.Left + $br.Width / 2.0)
          $cy = [int][Math]::Round($br.Top + $br.Height / 2.0)
          [AgyBridgeWin32]::ClickAt($cx, $cy, $true)
          Start-Sleep -Milliseconds 380
          if ($null -eq (Find-VisibleOnboardingDialog $w)) {
            return @{ ok = $true; found = $true; method = "mouse"; x = $cx; y = $cy; windowTitle = $wTitle }
          }
        }
      } catch {}

      # Tier 3: Focus button and send ENTER
      try {
        if ($hwnd -ne [IntPtr]::Zero) {
          $null = [AgyBridgeWin32]::SetForegroundWindow($hwnd)
          Start-Sleep -Milliseconds 80
        }
        $btn.SetFocus()
        Start-Sleep -Milliseconds 80
        [System.Windows.Forms.SendKeys]::SendWait("{ENTER}")
        Start-Sleep -Milliseconds 380
        if ($null -eq (Find-VisibleOnboardingDialog $w)) {
          return @{ ok = $true; found = $true; method = "enter"; windowTitle = $wTitle }
        }
      } catch {}

      return @{ ok = $false; found = $true; error = "dialog_remained_after_all_click_tiers"; windowTitle = $wTitle }
    }
    return @{ ok = $false; found = $false }
  } catch {
    return @{ ok = $false; found = $false; error = $_.Exception.Message }
  }
}

# Enable Per-Monitor DPI awareness so UIA physical BoundingRectangle matches SetCursorPos 1:1 (125%/150%/200% scaling!)
[AgyBridgeWin32]::EnablePerMonitorDpi()

# True non-blocking background C# stdin reader thread (avoids .NET 4.8 SyncTextReader blocking!)
[AgyBridgeWin32]::StartStdinReader()
$lastSig = ""
$lastDraftOnlySig = ""
$lastSidebarSig = ""
$lastSidebarPollMs = 0
$lastFullPollMs = 0
$lastOnboardingPollMs = 0
$onboardingCooldownUntilMs = 0
$lastInjectedDraft = $null
$lastInjectedCursor = ""
$lastSetDraftAtMs = 0
$prevRealDraft = ""
$suppressPcDraftUntilMs = 0
$suppressReviewUntilMs = 0
$suppressQueueUntilMs = 0
$lastPollMs = 0

Emit-Json @{ event = "bridge_ready"; ts = (Get-NowMs) }

$running = $true
while ($running) {
  $drained = @()
  $line = $null
  while ([AgyBridgeWin32]::Lines.TryDequeue([ref]$line)) {
    $trimmed = ([string]$line).Trim()
    if ($trimmed) { $drained += $trimmed }
  }

  # Coalesce back-to-back `set_draft` commands: only execute the LATEST keystroke so typing Android->PC is instant!
  $lastDraftIdx = -1
  $parsedCmds = @()
  for ($i = 0; $i -lt $drained.Count; $i++) {
    try {
      $c = $drained[$i] | ConvertFrom-Json
      $parsedCmds += $c
      if ($c.op -eq "set_draft") { $lastDraftIdx = $parsedCmds.Count - 1 }
    } catch {
      Emit-Json @{ event = "error"; message = $_.Exception.Message }
    }
  }

  for ($i = 0; $i -lt $parsedCmds.Count; $i++) {
    $cmd = $parsedCmds[$i]
    $reqId = $cmd.reqId
    if ($cmd.op -eq "set_draft" -and $i -lt $lastDraftIdx) {
      # Superseded by a newer keystroke already sitting in stdin queue!
      Emit-Json @{ event = "reply"; reqId = $reqId; result = @{ ok = $true; coalesced = $true } }
      continue
    }
    try {
      $res = @{ ok = $false; error = "unknown_op" }
      switch ($cmd.op) {
        "set_draft" {
          $txt = [string]($cmd.text)
          $cStart = if ($null -ne $cmd.cursorStart) { [int]$cmd.cursorStart } else { -1 }
          $cEnd = if ($null -ne $cmd.cursorEnd) { [int]$cmd.cursorEnd } else { $cStart }
          $lastInjectedDraft = $txt
          $lastInjectedCursor = "$cStart`:$cEnd"
          $lastDraftOnlySig = "$txt|$cStart`:$cEnd|"
          $lastSetDraftAtMs = Get-NowMs
          # Hard suppression window so stale PC reads NEVER bounce back and overwrite active Android typing!
          $suppressPcDraftUntilMs = $lastSetDraftAtMs + 2200
          $res = Set-ComposerText $txt $true $cStart $cEnd $false $false
        }
        "submit_prompt" {
          $txt = [string]($cmd.text)
          $attPaths = @()
          if ($null -ne $cmd.attachmentPaths) {
            foreach ($ap in $cmd.attachmentPaths) {
              if ($ap) { $attPaths += [string]$ap }
            }
          }
          $verifyExact = if ($null -ne $cmd.verifyExact) { [bool]$cmd.verifyExact } else { $true }
          $lastInjectedDraft = ""
          $lastInjectedCursor = "0:0"
          $lastDraftOnlySig = "|0:0|"
          $suppressPcDraftUntilMs = (Get-NowMs) + 2200
          $res = Submit-ComposerPrompt $txt $attPaths $verifyExact
        }
        "queued_message_action" {
          $qIdx = if ($null -ne $cmd.index) { [int]$cmd.index } else { 0 }
          $qAct = [string]$cmd.action
          $qTxt = [string]$cmd.text
          $suppressQueueUntilMs = (Get-NowMs) + 2200
          $res = Invoke-QueuedMessageAction $qAct $qIdx $qTxt
          if (-not $res.ok) {
            $suppressQueueUntilMs = 0
          }
        }
        "select_conversation" {
          $res = Select-ConversationInSidebar ([string]$cmd.title) ([string]$cmd.conversationId)
        }
        "new_conversation" {
          $res = Invoke-NewConversation
        }
        "select_model" {
          $res = Select-ModelInUi ([string]$cmd.displayName) ([string]$cmd.effortLabel) ([string]$cmd.subModelName)
        }
        "select_permission" {
          $res = Select-PermissionInUi ([string]$cmd.preset)
        }
        "review_changes_action" {
          $act = [string]$cmd.action
          $res = Invoke-ReviewChangesButton $act
          if ($res.ok -and ($act -eq "accept_all" -or $act -eq "reject_all")) {
            $suppressReviewUntilMs = (Get-NowMs) + 4500
          }
        }
        "attach_draft_files" {
          $attPaths = @()
          if ($null -ne $cmd.attachmentPaths) {
            foreach ($ap in $cmd.attachmentPaths) {
              if ($ap) { $attPaths += [string]$ap }
            }
          }
          $script:lastDraftAttSig = "__dirty__"
          $res = Paste-AttachmentFiles $attPaths
        }
        "remove_draft_attachment" {
          $rIdx = if ($null -ne $cmd.index) { [int]$cmd.index } else { 0 }
          $res = Remove-DraftAttachmentInComposer $rIdx
        }
        "dismiss_onboarding" {
          $onboardingCooldownUntilMs = 0
          $res = Try-DismissOnboardingDialog
          if ($res.ok -and $res.found) {
            Emit-Json @{
              event = "onboarding_dismissed"
              ts = (Get-NowMs)
              method = $res.method
              windowTitle = $res.windowTitle
            }
          }
        }
        "snapshot" {
          $snap = Read-PcUiSnapshot $true
          $res = @{ ok = $true; snapshot = $snap }
        }
        "quit" {
          Emit-Json @{ event = "reply"; reqId = $reqId; result = @{ ok = $true } }
          $running = $false
        }
      }
      if ($running) {
        Emit-Json @{ event = "reply"; reqId = $reqId; result = $res }
      }
    } catch {
      Emit-Json @{ event = "error"; message = $_.Exception.Message }
    }
  }
  if (-not $running -or [AgyBridgeWin32]::Eof) { break }

  $now = Get-NowMs
  # Lightweight onboarding check:
  # - When $script:msgInput is missing (e.g. account switch / IDE restart), check every 2.0s.
  # - Otherwise, run a single ~66ms FindFirst for the unique modal subtitle every 4.5s — zero event-loop stall!
  $obInterval = if ($null -eq $script:msgInput) { 2000 } else { 4500 }
  if (-not ($parsedCmds.Count -gt 0) -and $now -ge $onboardingCooldownUntilMs -and ($now - $lastOnboardingPollMs) -ge $obInterval) {
    $lastOnboardingPollMs = $now
    $mightHaveOb = ($null -eq $script:msgInput)
    if (-not $mightHaveOb -and $script:agentDoc -ne $null) {
      try {
        $subCond = New-Object System.Windows.Automation.PropertyCondition(
          [System.Windows.Automation.AutomationElement]::NameProperty,
          "A few things to know and two settings to review."
        )
        $subHit = $script:agentDoc.FindFirst([System.Windows.Automation.TreeScope]::Descendants, $subCond)
        if ($null -ne $subHit -and -not $subHit.Current.IsOffscreen) { $mightHaveOb = $true }
      } catch {}
    }
    if ($mightHaveOb) {
      $obRes = Try-DismissOnboardingDialog
      if ($obRes.ok -and $obRes.found) {
        $onboardingCooldownUntilMs = $now + 1500
        $script:lastDocScanMs = 0
        Emit-Json @{
          event = "onboarding_dismissed"
          ts = $now
          method = $obRes.method
          windowTitle = $obRes.windowTitle
        }
      } elseif ($obRes.found) {
        $onboardingCooldownUntilMs = $now + 2500
      }
    }
  }

  # Fast-tier draft+cursor poll (90ms, cached handle only -> ultra-responsive PC->Android typing!)
  # Heavy toolbar/extras poll (450ms) and sidebar poll (1600ms) run ONLY when stdin queue is empty so typing is never starved!
  $hasQueued = ($parsedCmds.Count -gt 0)
  if (-not $hasQueued -and ($now - $lastFullPollMs) -ge 450) {
    $lastFullPollMs = $now
    $lastPollMs = $now
    $wantSidebar = (($now - $lastSidebarPollMs) -ge 1600) -or ($lastSidebarPollMs -eq 0)
    if ($wantSidebar) { $lastSidebarPollMs = $now }
    $snap = Read-PcUiSnapshot $wantSidebar

    # Anti-flicker settle window: suppress stale Accept all / Reject all flags while Antigravity zin closes its panel!
    if ($now -lt $suppressReviewUntilMs) {
      $snap.hasAcceptAll = $false
      $snap.hasRejectAll = $false
      $snap.pendingFilesHeader = ""
    }
    # Anti-resurrection settle window for Queued Messages after Edit/Delete/Send now
    if ($now -lt $suppressQueueUntilMs) {
      $snap.queuedMessages = @()
    }

    $sidebarChanged = $false
    $emitSidebar = $null
    if ($wantSidebar -and $null -ne $snap.sidebarItems -and $snap.sidebarItems.Count -gt 0) {
      $sbSig = ($snap.sidebarItems | ForEach-Object { "$($_.conversationId):$($_.pinned):$($_.order):$($_.ageText):$($_.isActive):$($_.title)" }) -join "|"
      if ($sbSig -ne $lastSidebarSig) {
        $lastSidebarSig = $sbSig
        $sidebarChanged = $true
        $emitSidebar = $snap.sidebarItems
      }
    }

    $qSig = if ($null -ne $snap.queuedMessages -and $snap.queuedMessages.Count -gt 0) {
      ($snap.queuedMessages | ForEach-Object { $_.text }) -join "`n"
    } else { "" }
    $curKey = "$($snap.draftCursorStart):$($snap.draftCursorEnd)"
    $chipSig = if ($null -ne $snap.draftChips -and $snap.draftChips.Count -gt 0) {
      ($snap.draftChips | ForEach-Object { "$($_.provider):$($_.label):$($_.url)" }) -join ";"
    } else { "" }
    $fcSig = if ($null -ne $snap.uiFileChanges -and $snap.uiFileChanges.Count -gt 0) {
      ($snap.uiFileChanges | ForEach-Object { "$($_.count):$($_.additions):$($_.deletions)" }) -join ","
    } else { "" }
    $attSig = if ($null -ne $snap.draftAttachments -and $snap.draftAttachments.Count -gt 0) {
      ($snap.draftAttachments | ForEach-Object { "$($_.id):$($_.name):$(([string]$_.thumbBase64).Length)" }) -join ","
    } else { "" }
    $realDraft = [string]$snap.draft
    $draftClearedByPc = $false
    $inDraftSuppress = ($now -lt $suppressPcDraftUntilMs)
    # Detect genuine submit-clear on Antigravity Zin EVEN during the 2.2s suppression window!
    if ($inDraftSuppress -and $null -ne $lastInjectedDraft -and $lastInjectedDraft.Trim().Length -gt 0 -and ($now - $lastSetDraftAtMs) -ge 450 -and $realDraft.Trim().Length -eq 0) {
      $suppressPcDraftUntilMs = 0
      $lastInjectedDraft = ""
      $inDraftSuppress = $false
      $draftClearedByPc = $true
    } elseif (-not $inDraftSuppress -and $prevRealDraft.Trim().Length -gt 0 -and $realDraft.Trim().Length -eq 0) {
      $draftClearedByPc = $true
    }
    if (-not $inDraftSuppress) { $prevRealDraft = $realDraft }
    $lastDraftOnlySig = "$realDraft|$curKey|$chipSig"
    if ($inDraftSuppress) {
      $emitDraft = if ($null -ne $lastInjectedDraft) { $lastInjectedDraft } else { $snap.draft }
      $sig = "$($snap.nativeWindowOpen)|$($snap.modelText)|$($snap.permissionText)|$($snap.conversationTitle)|$($snap.hasAcceptAll)|$($snap.hasRejectAll)|$($snap.pendingFilesHeader)|$qSig|$($snap.liveElapsedText)|$fcSig|$attSig|$emitDraft|$lastInjectedCursor|$chipSig"
      if ($sig -ne $lastSig -or $sidebarChanged) {
        $lastSig = $sig
        $payload = @{
          event = "pc_state"
          ts = $now
          nativeWindowOpen = $snap.nativeWindowOpen
          windowTitle = $snap.windowTitle
          pid = $snap.pid
          draft = $emitDraft
          draftCursorStart = $snap.draftCursorStart
          draftCursorEnd = $snap.draftCursorEnd
          draftChips = $snap.draftChips
          draftAttachments = $snap.draftAttachments
          draftSuppressed = $true
          modelText = $snap.modelText
          permissionText = $snap.permissionText
          conversationTitle = $snap.conversationTitle
          hasAcceptAll = $snap.hasAcceptAll
          hasRejectAll = $snap.hasRejectAll
          pendingFilesHeader = $snap.pendingFilesHeader
          queuedMessages = $snap.queuedMessages
          liveElapsedText = $snap.liveElapsedText
          liveElapsedMs = $snap.liveElapsedMs
          uiFileChanges = $snap.uiFileChanges
        }
        if ($null -ne $emitSidebar) {
          $payload.sidebarItems = $emitSidebar
        }
        Emit-Json $payload
      }
    } else {
      $sig = "$($snap.nativeWindowOpen)|$($snap.modelText)|$($snap.permissionText)|$($snap.conversationTitle)|$($snap.hasAcceptAll)|$($snap.hasRejectAll)|$($snap.pendingFilesHeader)|$qSig|$($snap.liveElapsedText)|$fcSig|$attSig|$($snap.draft)|$curKey|$chipSig"
      if ($sig -ne $lastSig -or $sidebarChanged) {
        $lastSig = $sig
        $payload = @{
          event = "pc_state"
          ts = $now
          nativeWindowOpen = $snap.nativeWindowOpen
          windowTitle = $snap.windowTitle
          pid = $snap.pid
          draft = $snap.draft
          draftCursorStart = $snap.draftCursorStart
          draftCursorEnd = $snap.draftCursorEnd
          draftChips = $snap.draftChips
          draftAttachments = $snap.draftAttachments
          draftSuppressed = $false
          draftCleared = $draftClearedByPc
          modelText = $snap.modelText
          permissionText = $snap.permissionText
          conversationTitle = $snap.conversationTitle
          hasAcceptAll = $snap.hasAcceptAll
          hasRejectAll = $snap.hasRejectAll
          pendingFilesHeader = $snap.pendingFilesHeader
          queuedMessages = $snap.queuedMessages
          liveElapsedText = $snap.liveElapsedText
          liveElapsedMs = $snap.liveElapsedMs
          uiFileChanges = $snap.uiFileChanges
        }
        if ($null -ne $emitSidebar) {
          $payload.sidebarItems = $emitSidebar
        }
        Emit-Json $payload
      }
    }
  } elseif (-not $hasQueued -and $script:msgInput -ne $null -and ($now - $lastPollMs) -ge 90) {
    $inFastSuppress = ($now -lt $suppressPcDraftUntilMs)
    # During suppression, still allow fast detection of a genuine PC submit-clear after 450ms!
    if (-not $inFastSuppress -or ($null -ne $lastInjectedDraft -and $lastInjectedDraft.Trim().Length -gt 0 -and ($now - $lastSetDraftAtMs) -ge 450)) {
      $lastPollMs = $now
      $st = Read-MessageInputState
      if ($null -ne $st) {
        $fastText = [string]$st.text
        $fastCleared = $false
        if ($inFastSuppress) {
          if ($fastText.Trim().Length -eq 0) {
            $suppressPcDraftUntilMs = 0
            $lastInjectedDraft = ""
            $fastCleared = $true
            $inFastSuppress = $false
          }
        } elseif ($prevRealDraft.Trim().Length -gt 0 -and $fastText.Trim().Length -eq 0) {
          $fastCleared = $true
        }
        if (-not $inFastSuppress) {
          $prevRealDraft = $fastText
          $curKey = "$($st.cursorStart):$($st.cursorEnd)"
          $chipSig = if ($null -ne $st.chips -and $st.chips.Count -gt 0) {
            ($st.chips | ForEach-Object { "$($_.provider):$($_.label):$($_.url)" }) -join ";"
          } else { "" }
          $dSig = "$fastText|$curKey|$chipSig"
          if ($fastCleared -or $dSig -ne $lastDraftOnlySig) {
            $lastDraftOnlySig = $dSig
            Emit-Json @{
              event = "pc_draft_fast"
              ts = $now
              draft = $fastText
              draftCursorStart = $st.cursorStart
              draftCursorEnd = $st.cursorEnd
              draftChips = $st.chips
              draftCleared = $fastCleared
            }
          }
        }
      }
    }
  }

  Start-Sleep -Milliseconds 12
}
