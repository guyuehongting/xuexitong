param([string]$Src, [string]$Dst, [int]$X=0, [int]$Y=0, [int]$W=1080, [int]$H=600, [double]$Scale=1.0)
Add-Type -AssemblyName System.Drawing
$img=[System.Drawing.Image]::FromFile($Src)
$crop=New-Object System.Drawing.Bitmap $W,$H
$g=[System.Drawing.Graphics]::FromImage($crop)
$srcRect=New-Object System.Drawing.Rectangle $X,$Y,$W,$H
$dstRect=New-Object System.Drawing.Rectangle 0,0,$W,$H
$g.DrawImage($img,$dstRect,$srcRect,[System.Drawing.GraphicsUnit]::Pixel)
$g.Dispose()
if ($Scale -ne 1.0) {
  $nw=[int]($W*$Scale); $nh=[int]($H*$Scale)
  $big=New-Object System.Drawing.Bitmap $nw,$nh
  $g2=[System.Drawing.Graphics]::FromImage($big)
  $g2.InterpolationMode=[System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
  $g2.DrawImage($crop,(New-Object System.Drawing.Rectangle 0,0,$nw,$nh),(New-Object System.Drawing.Rectangle 0,0,$W,$H),[System.Drawing.GraphicsUnit]::Pixel)
  $g2.Dispose(); $crop.Dispose(); $crop=$big
}
$crop.Save($Dst,[System.Drawing.Imaging.ImageFormat]::Png); $crop.Dispose(); $img.Dispose()
Write-Output "saved $Dst"
