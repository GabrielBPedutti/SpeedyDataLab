param(
    [int]$Port = 8096,
    [switch]$NoBrowser
)

$ErrorActionPreference = 'Stop'
$diretorioAplicacao = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $diretorioAplicacao

$trava = $null
$processoJava = $null
$job = [IntPtr]::Zero
try {
    if ($Port -lt 1 -or $Port -gt 65535) {
        throw 'Porta invalida. Use um numero entre 1 e 65535.'
    }

    New-Item -ItemType Directory -Force -Path 'data' | Out-Null
    try {
        $arquivoTrava = Join-Path $diretorioAplicacao 'data/launcher.lock'
        $trava = [IO.File]::Open($arquivoTrava, 'OpenOrCreate', 'ReadWrite', 'None')
    } catch {
        throw 'Esta pasta ja tem uma instancia aberta. Use a janela existente.'
    }

    $java = $null
    if ($env:JAVA_HOME) {
        $caminhoJava = Join-Path $env:JAVA_HOME 'bin/java.exe'
        if (Test-Path -LiteralPath $caminhoJava) {
            $java = $caminhoJava
        }
    }
    if (-not $java) {
        $comandoJava = Get-Command java.exe -ErrorAction SilentlyContinue
        if ($comandoJava) {
            $java = $comandoJava.Source
        }
    }
    if (-not $java) {
        throw 'Java 17 ou superior necessario. Solicite a instalacao ao suporte e abra INICIAR.cmd novamente.'
    }

    $consultaVersao = New-Object Diagnostics.ProcessStartInfo
    $consultaVersao.FileName = $java
    $consultaVersao.Arguments = '-version'
    $consultaVersao.UseShellExecute = $false
    $consultaVersao.CreateNoWindow = $true
    $consultaVersao.RedirectStandardError = $true
    $consultaVersao.RedirectStandardOutput = $true
    $processoVersao = [Diagnostics.Process]::Start($consultaVersao)
    try {
        $textoVersao = $processoVersao.StandardError.ReadToEnd() + $processoVersao.StandardOutput.ReadToEnd()
        $processoVersao.WaitForExit()
        if ($processoVersao.ExitCode -ne 0 -or $textoVersao -notmatch '(?:version\s+"|openjdk\s+)(?<major>\d+)') {
            throw 'Nao foi possivel verificar a versao do Java.'
        }
        if ([int]$Matches.major -lt 17) {
            throw 'Java antigo detectado. Configure Java 17 ou superior em JAVA_HOME ou PATH.'
        }
    } finally {
        $processoVersao.Dispose()
    }

    $listener = New-Object Net.Sockets.TcpListener ([Net.IPAddress]::Loopback), $Port
    try {
        $listener.Start()
    } catch {
        $listener.Stop()
        $listener = New-Object Net.Sockets.TcpListener ([Net.IPAddress]::Loopback), 0
        $listener.Start()
    }
    $portaSelecionada = $listener.LocalEndpoint.Port
    $listener.Stop()
    $url = "http://127.0.0.1:$portaSelecionada"

    # O Job Object do Windows encerra o Java quando o inicializador fecha seu handle.
    Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;

public static class BetaProcessJob {
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)]
    static extern IntPtr CreateJobObject(IntPtr atributos, string nome);

    [DllImport("kernel32.dll")]
    static extern bool SetInformationJobObject(IntPtr job, int classe, IntPtr dados, uint tamanho);

    [DllImport("kernel32.dll")]
    public static extern bool AssignProcessToJobObject(IntPtr job, IntPtr processo);

    [DllImport("kernel32.dll")]
    public static extern bool CloseHandle(IntPtr handle);

    // Os campos seguem a ordem e a representação das estruturas nativas do Windows.
    [StructLayout(LayoutKind.Sequential)]
    struct LimitesBasicos {
        public long TempoPorProcesso;
        public long TempoPorJob;
        public uint Flags;
        public UIntPtr WorkingSetMinimo;
        public UIntPtr WorkingSetMaximo;
        public uint LimiteProcessosAtivos;
        public UIntPtr Afinidade;
        public uint ClassePrioridade;
        public uint ClasseAgendamento;
    }

    [StructLayout(LayoutKind.Sequential)]
    struct ContadoresIo {
        public ulong OperacoesLeitura;
        public ulong OperacoesEscrita;
        public ulong OutrasOperacoes;
        public ulong BytesLidos;
        public ulong BytesEscritos;
        public ulong OutrosBytes;
    }

    [StructLayout(LayoutKind.Sequential)]
    struct LimitesEstendidos {
        public LimitesBasicos Basicos;
        public ContadoresIo Io;
        public UIntPtr LimiteMemoriaProcesso;
        public UIntPtr LimiteMemoriaJob;
        public UIntPtr PicoMemoriaProcesso;
        public UIntPtr PicoMemoriaJob;
    }

    public static IntPtr Create() {
        const uint JobObjectLimitKillOnJobClose = 0x2000;
        const int JobObjectExtendedLimitInformation = 9;

        var job = CreateJobObject(IntPtr.Zero, null);
        if (job == IntPtr.Zero) {
            throw new Exception("Falha criando controle de inicializacao");
        }

        var limites = new LimitesEstendidos();
        limites.Basicos.Flags = JobObjectLimitKillOnJobClose;
        int tamanho = Marshal.SizeOf(limites);
        IntPtr ponteiro = Marshal.AllocHGlobal(tamanho);
        try {
            Marshal.StructureToPtr(limites, ponteiro, false);
            if (!SetInformationJobObject(job, JobObjectExtendedLimitInformation, ponteiro, (uint)tamanho)) {
                CloseHandle(job);
                throw new Exception("Falha configurando controle de inicializacao");
            }
        } finally {
            Marshal.FreeHGlobal(ponteiro);
        }
        return job;
    }
}
'@
    $job = [BetaProcessJob]::Create()
    $jar = Join-Path $PSScriptRoot 'speedy-datalab.jar'
    $diretorioSockets = Join-Path $diretorioAplicacao 'data'
    if (-not (Test-Path -LiteralPath $jar)) {
        throw 'Pacote incompleto. Extraia todo o ZIP e tente novamente.'
    }

    $argumentos = '"-Djdk.net.unixdomain.tmpdir=' + $diretorioSockets + '" -jar "' + $jar +
        '" --server.address=127.0.0.1 --server.port=' + $portaSelecionada
    $opcoesProcesso = @{
        FilePath = $java
        ArgumentList = $argumentos
        WorkingDirectory = $diretorioAplicacao
        WindowStyle = 'Hidden'
        PassThru = $true
        RedirectStandardOutput = Join-Path $diretorioAplicacao 'data/startup.log'
        RedirectStandardError = Join-Path $diretorioAplicacao 'data/startup-error.log'
    }
    $processoJava = Start-Process @opcoesProcesso
    if (-not [BetaProcessJob]::AssignProcessToJobObject($job, $processoJava.Handle)) {
        throw 'Nao foi possivel controlar o encerramento do Java.'
    }

    Write-Host 'Iniciando SpeedyDataLab. Aguarde...'
    Write-Host "Endereco: $url"
    Write-Host 'Mantenha esta janela aberta. Para encerrar, feche esta janela ou pressione Ctrl+C.'

    $isAplicacaoPronta = $false
    for ($tentativa = 0; $tentativa -lt 90; $tentativa++) {
        if ($processoJava.HasExited) {
            throw 'A aplicacao encerrou durante a inicializacao. Consulte data/startup.log e data/startup-error.log.'
        }
        try {
            $catalogo = Invoke-RestMethod "$url/api/catalog" -TimeoutSec 2
            if ($catalogo.products.Count -gt 0) {
                $isAplicacaoPronta = $true
                break
            }
        } catch {
            # A API ainda pode estar indisponível durante a inicialização.
        }
        Start-Sleep -Milliseconds 500
    }
    if (-not $isAplicacaoPronta) {
        throw 'A inicializacao demorou mais que o esperado. Consulte data/startup.log.'
    }

    Set-Content -LiteralPath (Join-Path $diretorioAplicacao 'data/endereco.txt') -Value $url -Encoding ASCII
    Write-Host 'Aplicacao pronta.'
    if (-not $NoBrowser) {
        Start-Process $url
    }

    $processoJava.WaitForExit()
    if ($processoJava.ExitCode -ne 0) {
        throw 'A aplicacao encerrou com erro. Consulte data/startup.log.'
    }
} catch {
    Write-Host ('Nao foi possivel iniciar: ' + $_.Exception.Message) -ForegroundColor Red
    exit 1
} finally {
    if ($job -ne [IntPtr]::Zero) {
        [void][BetaProcessJob]::CloseHandle($job)
    }
    if ($processoJava) {
        if (-not $processoJava.HasExited) {
            $processoJava.Kill()
        }
        $processoJava.Dispose()
    }
    if ($trava) {
        $trava.Dispose()
    }
}
