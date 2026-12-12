# Windows Credential Manager 读写（R2 S3 凭据）。
# 仅在本机进程内存中处理明文口令；凭据由 Credential Manager 的 DPAPI 加密保存，不落明文文件。
# 目标名：personal-kb-r2-prod（user=Access Key ID，password=Secret Access Key）。
# 不打印任何口令。

$script:CredTypeGeneric = 1
$script:CredPersistLocalMachine = 2

if (-not ('PersonalKbR2CredNative' -as [type])) {
    Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;

public static class PersonalKbR2CredNative
{
    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    public struct CREDENTIAL
    {
        public uint Flags;
        public uint Type;
        [MarshalAs(UnmanagedType.LPWStr)] public string TargetName;
        [MarshalAs(UnmanagedType.LPWStr)] public string Comment;
        public System.Runtime.InteropServices.ComTypes.FILETIME LastWritten;
        public uint CredentialBlobSize;
        public IntPtr CredentialBlob;
        public uint Persist;
        public uint AttributeCount;
        public IntPtr Attributes;
        [MarshalAs(UnmanagedType.LPWStr)] public string TargetAlias;
        [MarshalAs(UnmanagedType.LPWStr)] public string UserName;
    }

    [DllImport("advapi32.dll", EntryPoint = "CredWriteW", CharSet = CharSet.Unicode, SetLastError = true)]
    public static extern bool CredWrite(ref CREDENTIAL credential, uint flags);

    [DllImport("advapi32.dll", EntryPoint = "CredReadW", CharSet = CharSet.Unicode, SetLastError = true)]
    public static extern bool CredRead(string target, uint type, uint flags, out IntPtr credential);

    [DllImport("advapi32.dll", EntryPoint = "CredDeleteW", CharSet = CharSet.Unicode, SetLastError = true)]
    public static extern bool CredDelete(string target, uint type, uint flags);

    [DllImport("advapi32.dll", SetLastError = true)]
    public static extern void CredFree(IntPtr buffer);
}
'@
}

function Set-R2Credential {
    param(
        [Parameter(Mandatory = $true)][string]$Target,
        [Parameter(Mandatory = $true)][string]$AccessKey,
        [Parameter(Mandatory = $true)][System.Security.SecureString]$Secret
    )
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Secret)
    $blob = $null
    $credBlob = [IntPtr]::Zero
    try {
        $plain = ([Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)).TrimEnd([char]0)
        $blob = [Text.Encoding]::Unicode.GetBytes($plain)
        $credBlob = [Runtime.InteropServices.Marshal]::AllocHGlobal($blob.Length)
        [Runtime.InteropServices.Marshal]::Copy($blob, 0, $credBlob, $blob.Length)
        $credential = New-Object PersonalKbR2CredNative+CREDENTIAL
        $credential.Type = $script:CredTypeGeneric
        $credential.Persist = $script:CredPersistLocalMachine
        $credential.TargetName = $Target
        $credential.UserName = $AccessKey
        $credential.CredentialBlobSize = [uint32]$blob.Length
        $credential.CredentialBlob = $credBlob
        if (-not [PersonalKbR2CredNative]::CredWrite([ref]$credential, 0)) {
            throw "CredWrite 失败，Win32 错误码 $([Runtime.InteropServices.Marshal]::GetLastWin32Error())"
        }
    } finally {
        if ($blob -ne $null) { [Array]::Clear($blob, 0, $blob.Length) }
        if ($credBlob -ne [IntPtr]::Zero) {
            for ($i = 0; $i -lt $blob.Length; $i++) {
                [Runtime.InteropServices.Marshal]::WriteByte($credBlob, $i, 0)
            }
            [Runtime.InteropServices.Marshal]::FreeHGlobal($credBlob)
        }
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
        if ($plain -ne $null) { $plain = $null }
    }
}

function Get-R2Credential {
    param([Parameter(Mandatory = $true)][string]$Target)
    $credentialPtr = [IntPtr]::Zero
    if (-not [PersonalKbR2CredNative]::CredRead($Target, $script:CredTypeGeneric, 0, [ref]$credentialPtr)) {
        throw "凭据目标 '$Target' 不存在或不可读，Win32 错误码 $([Runtime.InteropServices.Marshal]::GetLastWin32Error())"
    }
    try {
        $credential = [Runtime.InteropServices.Marshal]::PtrToStructure(
            $credentialPtr, [type][PersonalKbR2CredNative+CREDENTIAL])
        $bytes = New-Object byte[] $credential.CredentialBlobSize
        [Runtime.InteropServices.Marshal]::Copy(
            $credential.CredentialBlob, $bytes, 0, $credential.CredentialBlobSize)
        # 某些 GUI 写入的通用凭据末尾会带 UTF-16 NUL，读侧统一裁掉，避免 SigV4 签名异常。
        $secret = ([Text.Encoding]::Unicode.GetString($bytes)).TrimEnd([char]0)
        $accessKey = $credential.UserName
        if ($null -ne $accessKey) { $accessKey = $accessKey.TrimEnd([char]0) }
        [Array]::Clear($bytes, 0, $bytes.Length)
        return [PSCustomObject]@{
            Target = $Target
            AccessKey = $accessKey
            Secret = $secret
        }
    } finally {
        [PersonalKbR2CredNative]::CredFree($credentialPtr)
    }
}

function Remove-R2Credential {
    param([Parameter(Mandatory = $true)][string]$Target)
    if ([PersonalKbR2CredNative]::CredDelete($Target, $script:CredTypeGeneric, 0)) {
        return $true
    }
    $errorCode = [Runtime.InteropServices.Marshal]::GetLastWin32Error()
    if ($errorCode -eq 1168) { return $false }
    throw "CredDelete 失败，Win32 错误码 $errorCode"
}

Export-ModuleMember -Function Set-R2Credential, Get-R2Credential, Remove-R2Credential
