Attribute VB_Name = "SGDeliveryLink"
Option Explicit
' SG Delivery #915 TESTING, Windows desktop Excel only.
' No workbook upload; only validated structured order fields are sent over HTTPS.
' The one-time seller credential is stored in Windows Credential Manager, never in the workbook.
Private Const Origin As String = "https://sg-delivery-link-testing.izzyan-fenester.workers.dev"
Private mPublisher As String
Private mBusy As Boolean
Private Const CredentialTarget As String = "SGDeliveryExcelTesting"
#If VBA7 Then
Private Type SellerCredential
    Flags As Long
    Kind As Long
    TargetName As LongPtr
    Comment As LongPtr
    LastWrittenLow As Long
    LastWrittenHigh As Long
    BlobSize As Long
#If Win64 Then
    Padding As Long
#End If
    Blob As LongPtr
    Persist As Long
    AttributeCount As Long
    Attributes As LongPtr
    TargetAlias As LongPtr
    UserName As LongPtr
End Type
Private Declare PtrSafe Function CredWriteW Lib "advapi32.dll" (ByRef credential As SellerCredential, ByVal flags As Long) As Long
Private Declare PtrSafe Function CredDeleteW Lib "advapi32.dll" (ByVal target As LongPtr, ByVal credentialType As Long, ByVal flags As Long) As Long
Private Declare PtrSafe Function CredReadW Lib "advapi32.dll" (ByVal target As LongPtr, ByVal credentialType As Long, ByVal flags As Long, ByRef credential As LongPtr) As Long
Private Declare PtrSafe Sub CredFree Lib "advapi32.dll" (ByVal buffer As LongPtr)
Private Declare PtrSafe Sub CopyMemory Lib "kernel32.dll" Alias "RtlMoveMemory" (ByVal destination As LongPtr, ByVal source As LongPtr, ByVal bytes As LongPtr)
#End If

Private Function StoredPublisherToken() As String
#If VBA7 Then
    Dim credential As LongPtr, blobPtr As LongPtr, cb As Long, value As String
    On Error GoTo Clean
    If CredReadW(StrPtr(CredentialTarget), 1, 0, credential) = 0 Then Exit Function
    If credential = 0 Then Exit Function
#If Win64 Then
    CopyMemory VarPtr(cb), credential + 32, 4
    CopyMemory VarPtr(blobPtr), credential + 40, LenB(blobPtr)
#Else
    CopyMemory VarPtr(cb), credential + 24, 4
    CopyMemory VarPtr(blobPtr), credential + 28, LenB(blobPtr)
#End If
    ' Generic credentials created via Windows Credential Manager hold Unicode text.
    If cb >= 64 And cb <= 512 And cb Mod 2 = 0 And blobPtr <> 0 Then
        value = String$(cb \ 2, vbNullChar)
        CopyMemory StrPtr(value), blobPtr, cb
        StoredPublisherToken = Trim$(Replace$(value, vbNullChar, ""))
    End If
Clean:
    If credential <> 0 Then CredFree credential
#End If
End Function

Private Function PersistSellerCredential(ByVal credentialValue As String) As Boolean
#If VBA7 Then
    Dim entry As SellerCredential, accountName As String
    accountName = "SG Delivery Seller"
    entry.Kind = 1
    entry.TargetName = StrPtr(CredentialTarget)
    entry.BlobSize = LenB(credentialValue)
    entry.Blob = StrPtr(credentialValue)
    entry.Persist = 2 ' Current Windows user, local machine.
    entry.UserName = StrPtr(accountName)
    PersistSellerCredential = (CredWriteW(entry, 0) <> 0)
#End If
End Function

Private Function ActivateSellerOnce() As String
    Dim code As String, req As Object, re As Object, val As String
    code = Trim$(InputBox("First use only: enter the seller activation code supplied by SG Delivery Admin. After activation, you only click Generate & Copy Link.", "Activate Seller"))
    If code = "" Then Exit Function
    Set re = CreateObject("VBScript.RegExp")
    re.Pattern = "^[A-Za-z0-9_-]{22}$"
    If Not re.Test(code) Then Err.Raise 5, , "Check your seller activation code."
    Set req = CreateObject("WinHttp.WinHttpRequest.5.1")
    req.Open "POST", Origin & "/v2/sellers/activate", False
    req.SetTimeouts 10000, 10000, 20000, 40000
    req.Option(6) = False
    req.SetRequestHeader "Content-Type", "application/json"
    req.Send "{""activationCode"":" & QuoteJson(code) & "}"
    code = ""
    If req.Status <> 201 Then Err.Raise 5, , "Seller activation code is invalid or expired. Contact admin."
    re.Pattern = """credential""\s*:\s*""([0-9a-f]{64})"""
    If Not re.Test(req.ResponseText) Then Err.Raise 5, , "Invalid activation response."
    val = re.Execute(req.ResponseText)(0).SubMatches(0)
    If Not PersistSellerCredential(val) Then Err.Raise 5, , "Windows could not save the seller registration. Contact admin."
    ActivateSellerOnce = val
End Function

Public Sub GenerateCopyDeliveryLink()
    Dim inp As Worksheet, dat As Worksheet, mp As Worksheet
    Dim count As Long, i As Long, j As Long, r As Long, n As Long, q As Long
    Dim awb As String, postal As String, key As String, datestr As String, startLoc As String, endLoc As String
    Dim rows As Object, used As Object, req As Object, payload As String, orders As String, items As String
    Dim amount As Double, price As String, token As String, result As String, re As Object, link As String
    Dim colsVar As Variant, colsQty As Variant
    If mBusy Then Exit Sub
    mBusy = True
    On Error GoTo Fail
    Set inp = ThisWorkbook.Worksheets("Batch Input")
    Set dat = ThisWorkbook.Worksheets("Batch Data")
    Set mp = ThisWorkbook.Worksheets("Map Optimization")
    Application.CalculateFull
    If ReadCell(mp, "A4") <> "Batch Input" Or ReadCell(mp, "K4") <> "READY" Then Err.Raise 5, , "Select Batch Input and resolve all route errors."
    count = IntValue(inp, "G2")
    If count < 1 Or count > 50 Or IntValue(inp, "B3") <> count Or IntValue(inp, "E3") <> 0 Or IntValue(inp, "G3") <> count Or ReadCell(inp, "H3") <> "OK" Or IntValue(mp, "I4") <> count Then Err.Raise 5, , "Resolve every Batch Input error."
    datestr = Format$(CDate(inp.Range("B2").Value), "yyyy-mm-dd")
    startLoc = UCase$(ReadCell(mp, "C4"))
    endLoc = Replace$(UCase$(ReadCell(mp, "F4")), " ", "_")
    If startLoc <> "WOODLANDS" And startLoc <> "TUAS" Then Err.Raise 5, , "Select a valid start checkpoint."
    If endLoc <> "WOODLANDS" And endLoc <> "TUAS" And endLoc <> "LAST_DELIVERY" Then Err.Raise 5, , "Select a valid end checkpoint."
    Set rows = CreateObject("Scripting.Dictionary")
    Set used = CreateObject("Scripting.Dictionary")
    For i = 0 To count - 1
        r = i + 5
        awb = ReadCell(dat, "P" & r)
        If rows.Exists(awb) Or Len(awb) <> 10 Or ReadCell(dat, "U" & r) <> "READY" Or ReadCell(dat, "AP" & r) <> "" Then Err.Raise 5, , "Missing, duplicate or invalid AWB."
        rows.Add awb, r
    Next i
    colsVar = Array("V", "W", "X", "Y", "Z", "AA")
    colsQty = Array("AB", "AC", "AD", "AE", "AF", "AG")
    For i = 0 To count - 1
        key = ReadCell(mp, "I" & i + 10)
        If Not rows.Exists(key) Or used.Exists(key) Or IntValue(mp, "F" & i + 10) <> i + 1 Then Err.Raise 5, , "The optimized stop list does not match the AWB list."
        used.Add key, True
        r = rows(key)
        postal = Right$("000000" & ReadCell(dat, "L" & r), 6)
        If postal <> Right$("000000" & ReadCell(mp, "G" & i + 10), 6) Then Err.Raise 5, , "Postal mismatch; recalculate."
        n = IntValue(dat, "S" & r)
        If n < 1 Or n > 6 Then Err.Raise 5, , "Review packing list."
        If Not IsNumeric(dat.Range("K" & r).Value2) Then Err.Raise 5, , "Review parcel amount."
        amount = CDbl(dat.Range("K" & r).Value2)
        If amount < 0 Or Abs(amount * 100# - Round(amount * 100#, 0)) > 0.00001 Then Err.Raise 5, , "Review parcel amount."
        price = Replace$(Format$(amount, "0.00"), Application.International(xlDecimalSeparator), ".")
        items = ""
        For j = 0 To n - 1
            q = IntValue(dat, CStr(colsQty(j)) & r)
            If q < 1 Or q > 999 Then Err.Raise 5, , "Review quantity."
            If j > 0 Then items = items & ","
            items = items & "{" & Pair("product", ReadCell(dat, "I" & r)) & "," & Pair("variant", ReadCell(dat, CStr(colsVar(j)) & r)) & ",""qty"":" & CStr(q) & "}"
        Next j
        If i > 0 Then orders = orders & ","
        orders = orders & "{" & Pair("awb", key) & "," & Pair("orderId", ReadCell(dat, "Q" & r)) & "," & Pair("postal", postal) & "," & Pair("customer", ReadCell(dat, "E" & r)) & "," & Pair("address", ReadCell(dat, "G" & r)) & "," & Pair("phone", ReadCell(dat, "N" & r)) & "," & Pair("payment", UCase$(ReadCell(dat, "J" & r))) & "," & Pair("amount", price) & "," & Pair("seller", ReadCell(dat, "B" & r)) & "," & Pair("notes", ReadCell(dat, "R" & r)) & ",""items"":[" & items & "]}"
    Next i
    If used.Count <> count Then Err.Raise 5, , "The route omitted orders."
    payload = "{""schema"":1," & Pair("runnerFp", "AUTO") & "," & Pair("deliveryDate", datestr) & "," & Pair("start", startLoc) & "," & Pair("end", endLoc) & ",""orders"":[" & orders & "]}"
    If Len(payload) > 160000 Then Err.Raise 5, , "Batch is too large."
    If mPublisher = "" Then mPublisher = StoredPublisherToken()
    If mPublisher = "" Then mPublisher = ActivateSellerOnce()
    If Len(mPublisher) <> 64 Then Err.Raise 5, , "Seller activation required."
    Set req = CreateObject("WinHttp.WinHttpRequest.5.1")
    req.Open "POST", Origin & "/v2/batches", False
    req.SetTimeouts 10000, 10000, 20000, 40000
    req.Option(6) = False ' Do not forward credentials to redirects.
    req.SetRequestHeader "Content-Type", "application/json"
    req.SetRequestHeader "Authorization", "Bearer " & mPublisher
    req.Send payload
    If req.Status = 403 Then
        mPublisher = ""
#If VBA7 Then
        Call CredDeleteW(StrPtr(CredentialTarget), 1, 0)
#End If
        Err.Raise 5, , "Seller registration is no longer active. Contact admin."
    End If
    If req.Status = 409 Then Err.Raise 5, , "AWB already assigned. Copy the existing link or contact admin."
    If req.Status <> 201 Then Err.Raise 5, , "Delivery link could not be generated. Review the batch and try again."
    result = req.ResponseText
    Set re = CreateObject("VBScript.RegExp")
    re.Pattern = """link""\s*:\s*""(https://sg-delivery-link-testing\.izzyan-fenester\.workers\.dev/d/[A-Za-z0-9_-]{43})"""
    If Not re.Test(result) Then Err.Raise 5, , "Invalid response from server."
    link = re.Execute(result)(0).SubMatches(0)
    mp.Range("N40").NumberFormat = "@"
    mp.Range("N40").Value2 = link
    mp.Range("N40").Copy
    MsgBox count & " parcels: delivery link copied. Paste into WhatsApp and share with the intended runner.", vbInformation, "SG Delivery"
    mBusy = False
    Exit Sub
Fail:
    mBusy = False
    MsgBox "Cannot generate link. " & Err.Description, vbExclamation, "SG Delivery"
End Sub

Private Function ReadCell(ByVal ws As Worksheet, ByVal addr As String) As String
    Dim v As Variant
    v = ws.Range(addr).Value2
    If IsError(v) Then Err.Raise 5, , "Formula error in " & ws.Name & " " & addr
    ReadCell = Trim$(CStr(v))
End Function

Private Function IntValue(ByVal ws As Worksheet, ByVal addr As String) As Long
    Dim v As Variant
    v = ws.Range(addr).Value2
    If IsError(v) Or Not IsNumeric(v) Then Err.Raise 5, , "Invalid number in " & ws.Name & " " & addr
    If CDbl(v) <> Fix(CDbl(v)) Then Err.Raise 5, , "Expected a whole number."
    IntValue = CLng(v)
End Function

Private Function Pair(ByVal k As String, ByVal v As String) As String
    Pair = QuoteJson(k) & ":" & QuoteJson(v)
End Function

Private Function QuoteJson(ByVal v As String) As String
    Dim i As Long, c As String, code As Long, s As String
    s = Chr$(34)
    For i = 1 To Len(v)
        c = Mid$(v, i, 1)
        code = AscW(c) And &HFFFF&
        Select Case code
            Case 34, 92: s = s & Chr$(92) & c
            Case 32 To 126: s = s & c
            Case Else: s = s & Chr$(92) & "u" & Right$("0000" & Hex$(code), 4)
        End Select
    Next i
    QuoteJson = s & Chr$(34)
End Function
