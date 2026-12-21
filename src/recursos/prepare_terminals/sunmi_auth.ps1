# Automação do SunmiAuthTool por UI Automation, chamada pelo ShellTool (Prepare Terminals).
#   -Modo status : só lê a ferramenta (aberta? logada? SN e créditos). Não clica em nada.
#   -Modo check  : seleciona o -Tipo e confere o valor, sem clicar em Do Auth (não gasta crédito).
#   -Modo auth   : seleciona o -Tipo, clica em Do Auth e, se a autorização der certo, fecha o diálogo:
#                  APP_DEBUG  -> Sim (a ferramenta reinicia o terminal);
#                  EN_ROM_DL  -> sem reiniciar (OK, ou Não se o diálogo perguntar).
#                  Gasta 1 crédito do tipo.
# Saída: uma informação por linha, no formato CHAVE=valor. ERRO=... indica falha (código de saída 1).
param(
    [Parameter(Mandatory = $true)][ValidateSet("status", "check", "auth")][string]$Modo,
    # Só estes dois tipos: os outros (MODIFY_SN, SEC_LEVEL1, TAMPER_CLEAR, DIS_ROM_DL...) mexem em SN e
    # segurança e nunca podem ser disparados pelo ShellTool
    [ValidateSet("APP_DEBUG", "EN_ROM_DL")][string]$Tipo = "APP_DEBUG"
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$AUTH_TYPE = $Tipo
$REINICIA = ($Tipo -eq "APP_DEBUG")

Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
Add-Type @"
using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Text;
public static class ShellToolWin32 {
    [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr hWnd, uint msg, IntPtr wParam, IntPtr lParam);
    [DllImport("user32.dll")] public static extern IntPtr GetDlgItem(IntPtr hDlg, int id);
    [DllImport("user32.dll")] static extern int GetDlgCtrlID(IntPtr hWnd);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetClassName(IntPtr hWnd, StringBuilder s, int max);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    static extern IntPtr SendMessageTimeout(IntPtr hWnd, uint msg, IntPtr wParam, StringBuilder lParam, uint flags, uint timeout, out IntPtr result);
    [DllImport("user32.dll", CharSet = CharSet.Unicode, EntryPoint = "SendMessageTimeoutW")]
    static extern IntPtr SendMessageTimeoutTexto(IntPtr hWnd, uint msg, IntPtr wParam, string lParam, uint flags, uint timeout, out IntPtr result);
    delegate bool EnumProc(IntPtr hWnd, IntPtr lParam);

    // Troca o texto de um controle de outro processo (WM_SETTEXT); usado para limpar o log antes do Do Auth
    public static bool DefinirTexto(IntPtr h, string texto) {
        IntPtr r;
        return SendMessageTimeoutTexto(h, 0x000C, IntPtr.Zero, texto, 0x0002, 2000, out r) != IntPtr.Zero;
    }
    [DllImport("user32.dll")] static extern bool EnumChildWindows(IntPtr parent, EnumProc proc, IntPtr lParam);

    // Texto de uma janela de outro processo (WM_GETTEXT; GetWindowText não lê controles de outro processo)
    public static string Texto(IntPtr h) {
        StringBuilder sb = new StringBuilder(4096);
        IntPtr r;
        if (SendMessageTimeout(h, 0x000D, (IntPtr)sb.Capacity, sb, 0x0002, 2000, out r) == IntPtr.Zero) return "";
        return sb.ToString();
    }

    // Filhos do diálogo: "classe|id|texto", para ler a mensagem (Static) e os botões (Button)
    public static string[] Filhos(IntPtr dlg) {
        List<string> lista = new List<string>();
        EnumChildWindows(dlg, (c, l) => {
            StringBuilder cls = new StringBuilder(64);
            GetClassName(c, cls, 64);
            lista.Add(cls.ToString() + "|" + GetDlgCtrlID(c) + "|" + Texto(c).Replace("\r", " ").Replace("\n", " "));
            return true;
        }, IntPtr.Zero);
        return lista.ToArray();
    }
}
"@

$AE = [System.Windows.Automation.AutomationElement]
$Escopo = [System.Windows.Automation.TreeScope]

function Sair-Com-Erro([string]$mensagem) {
    Write-Output ("ERRO=" + $mensagem)
    exit 1
}

function Buscar-Por-Id($raiz, [string]$id) {
    $cond = New-Object System.Windows.Automation.PropertyCondition($AE::AutomationIdProperty, $id)
    return $raiz.FindFirst($Escopo::Descendants, $cond)
}

function Janelas-Do-Processo([int]$processId) {
    $cond = New-Object System.Windows.Automation.PropertyCondition($AE::ProcessIdProperty, $processId)
    return $AE::RootElement.FindAll($Escopo::Children, $cond)
}

# Janela principal = a janela da ferramenta que tem o botão Do Auth
function Janela-Principal([int]$processId) {
    foreach ($j in (Janelas-Do-Processo $processId)) {
        if ($j.Current.ClassName -ne "#32770" -and (Buscar-Por-Id $j "button_auth")) {
            return $j
        }
    }
    return $null
}

# Combo pelo nome do rótulo ("AuthType:"); o AutomationId dele muda a cada execução
function Combo-AuthType($janela) {
    $cond = New-Object System.Windows.Automation.AndCondition(
        (New-Object System.Windows.Automation.PropertyCondition($AE::ControlTypeProperty, [System.Windows.Automation.ControlType]::ComboBox)),
        (New-Object System.Windows.Automation.PropertyCondition($AE::NameProperty, "AuthType:")))
    $combo = $janela.FindFirst($Escopo::Descendants, $cond)
    if (-not $combo) { $combo = Buscar-Por-Id $janela "comboBox1" }
    return $combo
}

function Valor-Do-Combo($combo) {
    $cond = New-Object System.Windows.Automation.PropertyCondition($AE::ControlTypeProperty, [System.Windows.Automation.ControlType]::Edit)
    $edit = $combo.FindFirst($Escopo::Children, $cond)
    $p = $null
    if ($edit -and $edit.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$p)) {
        return $p.Current.Value
    }
    if ($combo.TryGetCurrentPattern([System.Windows.Automation.ValuePattern]::Pattern, [ref]$p)) {
        return $p.Current.Value
    }
    return ""
}

function Texto-Do-Rotulo($janela, [string]$id) {
    $el = Buscar-Por-Id $janela $id
    if ($el) { return $el.Current.Name }
    return ""
}

# Campo de log da ferramenta (textBox_log); o AutomationId dele pode vir como número, então a classe Edit
# do WinForms serve de segunda opção (o Edit dentro dos combos tem a classe "Edit" simples)
function Handle-Do-Log($janela) {
    $el = Buscar-Por-Id $janela "textBox_log"
    if (-not $el) {
        $todos = $janela.FindAll($Escopo::Descendants, [System.Windows.Automation.Condition]::TrueCondition)
        foreach ($e in $todos) {
            if ($e.Current.ClassName -like "WindowsForms10.Edit*") { $el = $e; break }
        }
    }
    if ($el) { return [IntPtr]$el.Current.NativeWindowHandle }
    return [IntPtr]::Zero
}

function Texto-Do-Log([IntPtr]$hLog) {
    if ($hLog -eq [IntPtr]::Zero) { return "" }
    return (([ShellToolWin32]::Texto($hLog)) -replace "\s+", " ").Trim()
}

# Parte nova do log depois do Do Auth ("" se não mudou)
function Log-Novo([IntPtr]$hLog, [string]$antes) {
    $agora = Texto-Do-Log $hLog
    if ($agora -eq $antes) { return "" }
    if ($antes -and $agora.StartsWith($antes)) { return $agora.Substring($antes.Length).Trim() }
    return $agora
}

$ERRO_NO_LOG = "(?i)not\s*find\s*device|fail|error|exception|time\s*out|denied|invalid"

function Sair-Com-Erro-Do-Log([string]$log) {
    Write-Output ("LOG=" + $log)
    # A ferramenta não conseguiu falar com o terminal: nada foi autorizado nem gasto
    if ($log -match "(?i)not\s*find\s*device|GetAuthCode") { Write-Output "SEM_DISPOSITIVO=1" }
    Sair-Com-Erro ("SunmiAuthTool: " + $log)
}

function Escrever-Estado($janela) {
    $sn = (Texto-Do-Rotulo $janela "label_authsn") -replace '^\s*SN\s*:\s*', ''
    Write-Output ("SN=" + $sn.Trim())
    Write-Output ("CREDITOS=" + (Texto-Do-Rotulo $janela "label_cnt").Trim())
    Write-Output ("LOG=" + (Texto-Do-Log (Handle-Do-Log $janela)))
}

# ------------------------------------------------------------------------------------------------
$proc = Get-Process SunmiAuthTool -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $proc) {
    Write-Output "ABERTA=0"
    Write-Output "LOGADA=0"
    if ($Modo -ne "status") { Sair-Com-Erro "SunmiAuthTool is not open." }
    exit 0
}
Write-Output "ABERTA=1"

$janela = Janela-Principal $proc.Id
$logada = $false
if ($janela) {
    $botao = Buscar-Por-Id $janela "button_auth"
    $usuario = Texto-Do-Rotulo $janela "label_username"
    $logada = $botao.Current.IsEnabled -and $usuario.Trim().Length -gt 0
}
Write-Output ("LOGADA=" + $(if ($logada) { "1" } else { "0" }))

if ($Modo -eq "status") {
    if ($janela) { Escrever-Estado $janela }
    exit 0
}

# ------------------------------- modos check e auth ------------------------------------------------------
if (-not $logada) { Sair-Com-Erro "SunmiAuthTool is not logged in." }
Escrever-Estado $janela

# 1. Seleciona APP_DEBUG na lista do combo
$combo = Combo-AuthType $janela
if (-not $combo) { Sair-Com-Erro "AuthType combo box not found." }
$p = $null
if ($combo.TryGetCurrentPattern([System.Windows.Automation.ExpandCollapsePattern]::Pattern, [ref]$p)) {
    try { $p.Expand() } catch { }
    Start-Sleep -Milliseconds 300
}
$condItem = New-Object System.Windows.Automation.AndCondition(
    (New-Object System.Windows.Automation.PropertyCondition($AE::ControlTypeProperty, [System.Windows.Automation.ControlType]::ListItem)),
    (New-Object System.Windows.Automation.PropertyCondition($AE::NameProperty, $AUTH_TYPE)))
# Os itens só aparecem com a lista aberta, e ela demora um pouco para carregar
$item = $null
for ($i = 0; $i -lt 15 -and -not $item; $i++) {
    $item = $combo.FindFirst($Escopo::Descendants, $condItem)
    if (-not $item) { Start-Sleep -Milliseconds 200 }
}
if (-not $item) {
    if ($p) { try { $p.Collapse() } catch { } }
    Sair-Com-Erro "Option $AUTH_TYPE not found in the AuthType list."
}
$sel = $null
if (-not $item.TryGetCurrentPattern([System.Windows.Automation.SelectionItemPattern]::Pattern, [ref]$sel)) {
    Sair-Com-Erro "Could not select $AUTH_TYPE."
}
$sel.Select()
Start-Sleep -Milliseconds 300
if ($p) { try { $p.Collapse() } catch { } }
Start-Sleep -Milliseconds 300

# 2. Trava de segurança: só segue se o valor mostrado for exatamente APP_DEBUG
$valor = Valor-Do-Combo $combo
if ($valor -ne $AUTH_TYPE) {
    Sair-Com-Erro "AuthType shows '$valor', expected '$AUTH_TYPE'. Nothing was authorized."
}
Write-Output ("AUTHTYPE=" + $valor)
# O saldo é por tipo: só vale depois da seleção
Start-Sleep -Milliseconds 300
$creditosAntes = (Texto-Do-Rotulo $janela "label_cnt").Trim()
Write-Output ("CREDITOS_TIPO=" + $creditosAntes)
if ($Modo -eq "check") { exit 0 }

# 3. Do Auth. PostMessage(BM_CLICK) não espera o diálogo modal fechar (Invoke pode ficar preso nele)
$botao = Buscar-Por-Id $janela "button_auth"
$hwnd = [IntPtr]$botao.Current.NativeWindowHandle
if ($hwnd -eq [IntPtr]::Zero) { Sair-Com-Erro "Do Auth button has no window handle." }
$hLog = Handle-Do-Log $janela
# Limpa o log: se a ferramenta repetir o mesmo erro da vez anterior, o texto novo ainda é percebido
if ($hLog -ne [IntPtr]::Zero) { [void][ShellToolWin32]::DefinirTexto($hLog, "") }
Start-Sleep -Milliseconds 200
$logAntes = Texto-Do-Log $hLog
Write-Output ("LOG_LIMPO=" + $(if ($logAntes) { "0" } else { "1" }))
[void][ShellToolWin32]::PostMessage($hwnd, 0x00F5, [IntPtr]::Zero, [IntPtr]::Zero)
Write-Output "DOAUTH=1"

# 4. Espera o diálogo de resultado (#32770) do mesmo processo, até 90 s. O texto é lido direto da janela
#    (WM_GETTEXT); o diálogo só conta quando já tem texto e botões, porque logo ao ser criado ainda está vazio,
#    e a ferramenta pode mostrar outra janela antes (ex.: aguarde) sem botões.
$dialogo = $null
$texto = ""
$botoes = @()
$ultimoVisto = ""
for ($i = 0; $i -lt 180 -and -not $dialogo; $i++) {
    Start-Sleep -Milliseconds 500
    # Erros (ex.: "Not Find Device!") a ferramenta só escreve no log, sem diálogo: para na hora
    $logNovo = Log-Novo $hLog $logAntes
    if ($logNovo -and $logNovo -notmatch "(?i)success" -and $logNovo -match $ERRO_NO_LOG) {
        Sair-Com-Erro-Do-Log $logNovo
    }
    foreach ($j in (Janelas-Do-Processo $proc.Id)) {
        if ($j.Current.ClassName -ne "#32770") { continue }
        $h = [IntPtr]$j.Current.NativeWindowHandle
        $partes = @()
        $btns = @()
        foreach ($f in [ShellToolWin32]::Filhos($h)) {
            $c = $f.Split("|", 3)
            if ($c[0] -eq "Static" -and $c[2].Trim()) { $partes += $c[2].Trim() }
            if ($c[0] -eq "Button") { $btns += ($c[1] + ":" + ($c[2] -replace "&", "")) }
        }
        $ultimoVisto = "title '" + [ShellToolWin32]::Texto($h) + "', text '" + ($partes -join " ") + "', buttons " + ($btns -join ", ")
        if ($partes.Count -gt 0 -and $btns.Count -gt 0) {
            $dialogo = $j
            $texto = (($partes -join " ") -replace "\s+", " ").Trim()
            $botoes = $btns
            break
        }
    }
}
if (-not $dialogo) {
    # O log pode ter repetido o mesmo erro da vez anterior (sem mudar o texto)
    $logAgora = Texto-Do-Log $hLog
    if ($logAgora -match $ERRO_NO_LOG -and $logAgora -notmatch "(?i)success") { Sair-Com-Erro-Do-Log $logAgora }
    if ($ultimoVisto) { Sair-Com-Erro "The result dialog could not be read within 90 s (last seen: $ultimoVisto). Check SunmiAuthTool." }
    Sair-Com-Erro "No dialog appeared within 90 s after Do Auth. Check SunmiAuthTool."
}
$hDialogo = [IntPtr]$dialogo.Current.NativeWindowHandle
Write-Output ("DIALOGO_TITULO=" + [ShellToolWin32]::Texto($hDialogo))
Write-Output ("DIALOGO=" + $texto)
Write-Output ("DIALOGO_BOTOES=" + ($botoes -join ", "))
if ($texto -notmatch "(?i)success") {
    Sair-Com-Erro "Authorization was not confirmed: '$texto' (dialog left open in SunmiAuthTool)."
}

# 5. Botão que fecha o diálogo, pelo id do Windows (não depende do idioma); sem ele, pelo nome.
#    APP_DEBUG: Sim/Yes (6), que reinicia o terminal.
#    EN_ROM_DL: não precisa reiniciar -> OK (1); se o diálogo perguntar, Não/No (7); senão Fechar/Cancel (2).
if ($REINICIA) {
    $ids = @(6)
    $nomes = @("Sim", "Yes", "OK")
} else {
    $ids = @(1, 7, 2)
    $nomes = @("OK", "Não", "No", "Fechar", "Close", "Cancelar", "Cancel")
}
$hSim = [IntPtr]::Zero
foreach ($id in $ids) {
    $hSim = [ShellToolWin32]::GetDlgItem($hDialogo, $id)
    if ($hSim -ne [IntPtr]::Zero) { break }
}
if ($hSim -eq [IntPtr]::Zero) {
    foreach ($b in $botoes) {
        $c = $b.Split(":", 2)
        if ($c[1].Trim() -in $nomes) { $hSim = [ShellToolWin32]::GetDlgItem($hDialogo, [int]$c[0]); break }
    }
}
if ($hSim -eq [IntPtr]::Zero) { Sair-Com-Erro "Button to close the dialog not found ($($botoes -join ', ')). Close it manually." }
Write-Output ("BOTAO=" + ([ShellToolWin32]::Texto($hSim) -replace "&", ""))
[void][ShellToolWin32]::PostMessage($hSim, 0x00F5, [IntPtr]::Zero, [IntPtr]::Zero)

# Confere que o diálogo fechou (o clique foi aceito)
$fechou = $false
for ($i = 0; $i -lt 20 -and -not $fechou; $i++) {
    Start-Sleep -Milliseconds 500
    $fechou = $true
    foreach ($j in (Janelas-Do-Processo $proc.Id)) {
        if ([IntPtr]$j.Current.NativeWindowHandle -eq $hDialogo) { $fechou = $false }
    }
}
if (-not $fechou) { Sair-Com-Erro "The dialog button was clicked but the dialog is still open. Close it manually in SunmiAuthTool." }
Write-Output "SIM=1"

Start-Sleep -Seconds 2
Write-Output ("CREDITOS_ANTES=" + $creditosAntes)
Escrever-Estado $janela
exit 0
