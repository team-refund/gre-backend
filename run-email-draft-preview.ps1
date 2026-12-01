Push-Location $PSScriptRoot
try {
  .\gradlew.bat bootRun '--args=--spring.profiles.include=email-draft-preview'
  exit $LASTEXITCODE
} finally {
  Pop-Location
}
