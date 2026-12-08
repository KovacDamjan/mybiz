"""Owner-only test maintenance; exercised only against disposable CI databases."""
def verify_test_maintenance(req, api, other_org, period_path, frozen_snapshot, unrelated_draft):
    root=api+"/administration/test-invoices"
    clean_phrase={"confirmation":"POČISTI TESTNE RAČUNE"}
    restore_phrase={"confirmation":"OBNOVI TESTNE RAČUNE"}
    preview=req(root+"/preview")
    assert preview["invoices"]>=1 and len(preview["fingerprint"])==64
    req(f"/api/v1/organizations/{other_org}/administration/test-invoices/preview",403)
    req(root+"/backups",403,"POST",{"fingerprint":preview["fingerprint"]})
    req(root+"/backups",409,"POST",{"fingerprint":"0"*64},csrf=True)
    backup=req(root+"/backups",200,"POST",{"fingerprint":preview["fingerprint"]},csrf=True)
    url=root+"/backups/"+backup["id"]
    saved=req(url+"/file")
    assert saved["backupId"]==backup["id"]
    assert any(row["draft_id"]==period_path.rsplit("/",1)[1] for row in saved["records"]["invoices"])
    assert all(row["snapshot"]["mode"]=="TEST" for row in saved["records"]["invoices"])
    assert req(period_path+"/test-issuance")==frozen_snapshot
    before=req(unrelated_draft)
    req(url+"/clean",400,"POST",{"confirmation":"invalid"},csrf=True)
    req(url+"/clean",403,"POST",clean_phrase)
    assert req(url+"/clean",200,"POST",clean_phrase,csrf=True)["invoices"]==preview["invoices"]
    req(period_path,404)
    assert req(unrelated_draft)==before
    assert req(root+"/preview")["invoices"]==0
    req(url+"/clean",409,"POST",clean_phrase,csrf=True)
    assert req(url+"/restore",200,"POST",restore_phrase,csrf=True)["invoices"]==preview["invoices"]
    assert req(period_path+"/test-issuance")==frozen_snapshot
    assert req(unrelated_draft)==before
    req(url+"/restore",409,"POST",restore_phrase,csrf=True)
    print("Owner test-invoice maintenance passed: private backup, scope, confirmation, cleanup and restore.")
