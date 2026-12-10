param([string]$OutDir = ".vision-out\samples")
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

# 生成里程碑一③视觉模型测试样图：名片/白板/聊天截图 各 5 张（合成图，非真实照片）。
# 用法（仓库根目录）：powershell -ExecutionPolicy Bypass -File scripts/dev-vision-samples.ps1
# 输出 .vision-out/samples/*.png|jpg 与 manifest.json（ground truth）。
# 合成样图文字清晰无噪声；真实照片的准确度要老板人工判读，本脚本不替代。

if (-not (Test-Path $OutDir)) { New-Item -ItemType Directory -Path $OutDir -Force | Out-Null }
$manifest = New-Object System.Collections.Generic.List[object]
$utf8Bom = New-Object System.Text.UTF8Encoding($true)

function Save-Image($bmp, $file, $kind, $lines) {
  $p = Join-Path $OutDir $file
  if ($file -match '\.jpg$') { $codec = [System.Drawing.Imaging.ImageCodecInfo]::GetImageEncoders() | Where-Object { $_.MimeType -eq 'image/jpeg' }; $ep = New-Object System.Drawing.Imaging.EncoderParameters(1); $ep.Param[0] = New-Object System.Drawing.Imaging.EncoderParameter([System.Drawing.Imaging.Encoder]::Quality, [long]88); $bmp.Save($p, $codec, $ep) }
  else { $bmp.Save($p, [System.Drawing.Imaging.ImageFormat]::Png) }
  $bmp.Dispose()
  $manifest.Add([pscustomobject]@{ file = $file; kind = $kind; lines = $lines })
}

function New-Font([string]$fam, [single]$size, [bool]$bold) {
  $style = 'Regular'; if ($bold) { $style = 'Bold' }
  New-Object System.Drawing.Font($fam, $size, $style, [System.Drawing.GraphicsUnit]::Pixel)
}
# ---- 数据（每类 5 个变体）----
$cn = @('陈志明','刘雨桐','张恒瑞','许安琪','郑柏舟')
$ct = @('客户经理','合伙人','工程总监','课程顾问','执业律师')
$cc = @('华信贸易有限公司','蓝海建筑设计事务所','恒瑞机电工程(深圳)有限公司','春晖教育科技(北京)有限公司','郑柏舟律师事务所')
$cp = @('137 2456 8890','138 0013 8000','0755-8321 4567','010-6523 9908','139 0294 5566')
$ce = @('chenzm@huaxin-trade.com','liuyt@bharch.cn','zhanghr@hengrui-mep.com','xuaq@chunhui-edu.com','zbz-law@163.com')
$ca = @('广州市天河区体育西路123号18楼','深圳市南山区科苑南路3312号','深圳市宝安区兴业路1108号','北京市海淀区中关村大街27号','上海市浦东新区世纪大道636号')
$cbg = @('#F7F3E8','#EAF2F8','#F2F8EA','#F8EAEA','#EDEAF8')

# ---- 名片 ----
for ($i = 0; $i -lt 5; $i++) {
  $bmp = New-Object System.Drawing.Bitmap 640,400
  $g = [System.Drawing.Graphics]::FromImage($bmp)
  $g.Clear([System.Drawing.Color]::White)
  $brush = New-Object System.Drawing.SolidBrush([System.Drawing.ColorTranslator]::FromHtml($cbg[$i]))
  $g.FillRectangle($brush, 0, 0, 640, 400)
  $pen = New-Object System.Drawing.Pen([System.Drawing.Color]::FromArgb(90,90,90), 2)
  $g.DrawRectangle($pen, 4, 4, 632, 392)
  $fName = New-Font 'Microsoft YaHei' 30 $true
  $fTitle = New-Font 'Microsoft YaHei' 15 $false
  $fCo = New-Font 'Microsoft YaHei' 17 $true
  $fSm = New-Font 'Microsoft YaHei' 13 $false
  $g.DrawString($cn[$i], $fName, [System.Drawing.Brushes]::Black, 40, 44)
  $g.DrawString($ct[$i], $fTitle, [System.Drawing.Brushes]::DimGray, 200, 58)
  $g.DrawString($cc[$i], $fCo, [System.Drawing.Brushes]::Black, 40, 100)
  $g.DrawString('电话：' + $cp[$i], $fSm, [System.Drawing.Brushes]::Black, 40, 160)
  $g.DrawString('邮箱：' + $ce[$i], $fSm, [System.Drawing.Brushes]::Black, 40, 195)
  $g.DrawString('地址：' + $ca[$i], $fSm, [System.Drawing.Brushes]::Black, 40, 230)
  $ext = '.png'; if ($i -eq 4) { $ext = '.jpg' }
  Save-Image $bmp ("card" + ($i+1) + $ext) '名片' @($cn[$i], $cc[$i], $ct[$i], ('电话：' + $cp[$i]), ('邮箱：' + $ce[$i]), ('地址：' + $ca[$i]))
  $g.Dispose()
}

# ---- 白板 ----
$bt = @('Q1 冲刺排期','项目周会白板','机房迁移计划','培训安排','招聘面试白板')
$bl = @(
  @('3月2日 需求评审','3月9日 接口联调','3月16日 提测','3月23日 发布 v1.2'),
  @('周一 提案比稿','周三 客户反馈','周五 内部评审','下周一 修改稿确认'),
  @('周六 09:00 停机','09:30 拆线','13:00 上架','16:00 业务验证'),
  @('上午 Windows 基础','下午 Excel 进阶','次日上午 复习测验','次日下午 结业'),
  @('09:00 简历初筛','10:30 笔试','14:00 面试 A 组','16:30 面试 B 组')
)

# ---- 白板绘制 ----
for ($i = 0; $i -lt 5; $i++) {
  $bmp = New-Object System.Drawing.Bitmap 900,560
  $g = [System.Drawing.Graphics]::FromImage($bmp)
  $g.Clear([System.Drawing.Color]::White)
  $frame = New-Object System.Drawing.Pen([System.Drawing.Color]::FromArgb(70,70,70), 14)
  $g.DrawRectangle($frame, 7, 7, 886, 546)
  $fT = New-Font 'Microsoft YaHei' 34 $true
  $fL = New-Font 'Microsoft YaHei' 26 $false
  $fLb = New-Font 'Microsoft YaHei' 26 $true
  $g.DrawString($bt[$i], $fT, [System.Drawing.Brushes]::Black, 60, 50)
  $y = 130
  foreach ($line in $bl[$i]) {
    $g.DrawString($line, $fL, [System.Drawing.Brushes]::Black, 60, $y)
    $y += 60
  }
  $ext = '.png'; if ($i -eq 3) { $ext = '.jpg' }
  $all = @($bt[$i]) + $bl[$i]
  Save-Image $bmp ("board" + ($i+1) + $ext) '白板' $all
  $g.Dispose()
}

# ---- 聊天截图 ----
$chat = @(
  @('王芳：明天上午十点开会，别迟到','李强：收到','王芳：会议改到 11 点，会议室 302','李强：好的，我带笔记本'),
  @('妈妈：周末回家吃饭吗','我：回，周六上午到家','妈妈：给你炖了汤','我：好嘞，妈'),
  @('李经理：报价单今天能发吗','我：下午三点前发您','李经理：好，参数表一起','我：收到'),
  @('小周：接口文档 v2 更新了','我：谢谢，我下午看','小周：改动点标了评论','我：好，辛苦'),
  @('房东：下月房租 3500，月底前转','我：周六转账给您','房东：好，备注房间号','我：好的房东')
)

# ---- 聊天截图绘制 ----

# ---- 聊天截图绘制 ----
for ($i = 0; $i -lt 5; $i++) {
  $bmp = New-Object System.Drawing.Bitmap 360,640
  $g = [System.Drawing.Graphics]::FromImage($bmp)
  $g.Clear([System.Drawing.Color]::White)
  $hb = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(238,238,238))
  $g.FillRectangle($hb, 0, 0, 360, 52)
  $fSp = New-Font 'Microsoft YaHei' 11 $false
  $fMsg = New-Font 'Microsoft YaHei' 15 $false
  $g.DrawString('消息', $fMsg, [System.Drawing.Brushes]::Black, 14, 16)
  $y = 64
  foreach ($msg in $chat[$i]) {
  $k = 0
    $sp, $body = $msg -split '：', 2
    $w = [Math]::Min(300, [Math]::Ceiling($g.MeasureString($body, $fMsg).Width) + 24)
    $leftSide = ($k % 2 -eq 0)
    $bx = 16; if (-not $leftSide) { $bx = 344 - $w }
    $bh = 48
    $bub = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(242,242,242))
    if ($k % 2 -eq 1) { $bub = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(209,232,202)) }
    $g.FillRectangle($bub, $bx, $y, $w, $bh)
    $g.DrawString($sp, $fSp, [System.Drawing.Brushes]::DimGray, $bx + 10, $y + 4)
    $g.DrawString($body, $fMsg, [System.Drawing.Brushes]::Black, $bx + 10, $y + 20)
    $y += $bh + 12
    $k++
  }
  $ext = '.png'; if ($i -eq 4) { $ext = '.jpg' }
  $msgs = $chat[$i] | ForEach-Object { ($_ -split '：', 2)[1] }
  Save-Image $bmp ("chat" + ($i+1) + $ext) '聊天截图' $msgs
  $g.Dispose()
}
# ---- 落盘 manifest（ground truth）----
$manifestJson = $manifest | ConvertTo-Json -Depth 3
[IO.File]::WriteAllText((Join-Path $OutDir 'manifest.json'), $manifestJson, $utf8Bom)
Write-Host ("已生成 " + $manifest.Count + " 张样图到 " + $OutDir)
