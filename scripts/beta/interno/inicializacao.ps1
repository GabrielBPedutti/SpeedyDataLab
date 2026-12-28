param([int]$Port=8096,[switch]$NoBrowser)
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $root
$lock=$null;$process=$null;$job=[IntPtr]::Zero
try {
 if($Port -lt 1 -or $Port -gt 65535){throw 'Porta invalida. Use um numero entre 1 e 65535.'}
 New-Item -ItemType Directory -Force -Path 'data' | Out-Null
 try{$lock=[IO.File]::Open((Join-Path $root 'data/launcher.lock'),'OpenOrCreate','ReadWrite','None')}catch{throw 'Esta pasta ja tem uma instancia aberta. Use a janela existente.'}
 $java=$null
 if($env:JAVA_HOME){$candidate=Join-Path $env:JAVA_HOME 'bin/java.exe';if(Test-Path -LiteralPath $candidate){$java=$candidate}}
 if(-not $java){$command=Get-Command java.exe -ErrorAction SilentlyContinue;if($command){$java=$command.Source}}
 if(-not $java){throw 'Java 17 ou superior necessario. Solicite a instalacao ao suporte e abra INICIAR.cmd novamente.'}
 $info=New-Object Diagnostics.ProcessStartInfo
 $info.FileName=$java;$info.Arguments='-version';$info.UseShellExecute=$false;$info.CreateNoWindow=$true;$info.RedirectStandardError=$true;$info.RedirectStandardOutput=$true
 $version=[Diagnostics.Process]::Start($info)
 try{$versionText=$version.StandardError.ReadToEnd()+$version.StandardOutput.ReadToEnd();$version.WaitForExit();if($version.ExitCode -ne 0 -or $versionText -notmatch '(?:version\s+"|openjdk\s+)(?<major>\d+)'){throw 'Nao foi possivel verificar a versao do Java.'};if([int]$Matches.major -lt 17){throw 'Java antigo detectado. Configure Java 17 ou superior em JAVA_HOME ou PATH.'}}finally{$version.Dispose()}
 $listener=New-Object Net.Sockets.TcpListener ([Net.IPAddress]::Loopback),$Port
 try{$listener.Start()}catch{$listener.Stop();$listener=New-Object Net.Sockets.TcpListener ([Net.IPAddress]::Loopback),0;$listener.Start()}
 $actualPort=$listener.LocalEndpoint.Port;$listener.Stop();$url="http://127.0.0.1:$actualPort"
 # Closing the launcher closes the OS job and terminates its Java child.
 Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class BetaProcessJob {
 [DllImport("kernel32.dll", CharSet=CharSet.Unicode)] static extern IntPtr CreateJobObject(IntPtr attrs,string name);
 [DllImport("kernel32.dll")] static extern bool SetInformationJobObject(IntPtr job,int kind,IntPtr data,uint size);
 [DllImport("kernel32.dll")] public static extern bool AssignProcessToJobObject(IntPtr job,IntPtr process);
 [DllImport("kernel32.dll")] public static extern bool CloseHandle(IntPtr handle);
 [StructLayout(LayoutKind.Sequential)] struct Basic {public long A,B;public uint Flags;public UIntPtr Min,Max;public uint Active;public UIntPtr Affinity;public uint Priority,Scheduling;}
 [StructLayout(LayoutKind.Sequential)] struct Io {public ulong A,B,C,D,E,F;}
 [StructLayout(LayoutKind.Sequential)] struct Extended {public Basic Basic;public Io Io;public UIntPtr A,B,C,D;}
 public static IntPtr Create(){var job=CreateJobObject(IntPtr.Zero,null);if(job==IntPtr.Zero)throw new Exception("Falha criando controle de inicializacao");var data=new Extended();data.Basic.Flags=0x2000;int size=Marshal.SizeOf(data);IntPtr pointer=Marshal.AllocHGlobal(size);try{Marshal.StructureToPtr(data,pointer,false);if(!SetInformationJobObject(job,9,pointer,(uint)size)){CloseHandle(job);throw new Exception("Falha configurando controle de inicializacao");}}finally{Marshal.FreeHGlobal(pointer);}return job;}
}
'@
 $job=[BetaProcessJob]::Create()
 $jar=Join-Path $PSScriptRoot 'speedy-datalab.jar';$socket=Join-Path $root 'data'
 if(-not(Test-Path -LiteralPath $jar)){throw 'Pacote incompleto. Extraia todo o ZIP e tente novamente.'}
 $arguments='"-Djdk.net.unixdomain.tmpdir='+$socket+'" -jar "'+$jar+'" --server.address=127.0.0.1 --server.port='+$actualPort
 $process=Start-Process -FilePath $java -ArgumentList $arguments -WorkingDirectory $root -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $root 'data/startup.log') -RedirectStandardError (Join-Path $root 'data/startup-error.log')
 if(-not [BetaProcessJob]::AssignProcessToJobObject($job,$process.Handle)){throw 'Nao foi possivel controlar o encerramento do Java.'}
 Write-Host 'Iniciando SpeedyDataLab. Aguarde...'
 Write-Host "Endereco: $url"
 Write-Host 'Mantenha esta janela aberta. Para encerrar, feche esta janela ou pressione Ctrl+C.'
 $ready=$false
 for($i=0;$i -lt 90;$i++){
  if($process.HasExited){throw 'A aplicacao encerrou durante a inicializacao. Consulte data/startup.log e data/startup-error.log.'}
  try{$catalog=Invoke-RestMethod "$url/api/catalog" -TimeoutSec 2;if($catalog.products.Count -gt 0){$ready=$true;break}}catch{}
  Start-Sleep -Milliseconds 500
 }
 if(-not $ready){throw 'A inicializacao demorou mais que o esperado. Consulte data/startup.log.'}
 Set-Content -LiteralPath (Join-Path $root 'data/endereco.txt') -Value $url -Encoding ASCII
 Write-Host 'Aplicacao pronta.'
 if(-not $NoBrowser){Start-Process $url}
 $process.WaitForExit()
 if($process.ExitCode -ne 0){throw 'A aplicacao encerrou com erro. Consulte data/startup.log.'}
}catch{Write-Host ('Nao foi possivel iniciar: '+$_.Exception.Message) -ForegroundColor Red;exit 1}
finally{if($job -ne [IntPtr]::Zero){[void][BetaProcessJob]::CloseHandle($job)};if($process){if(-not $process.HasExited){$process.Kill()};$process.Dispose()};if($lock){$lock.Dispose()}}
