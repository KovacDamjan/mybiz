package si.mybiz.invoices;

import java.security.Principal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;
import si.mybiz.directory.PartnerDirectory;

@RestController
@RequestMapping("/api/v1/organizations/{org}/invoice-settings/vat-status")
public class InvoiceVatSettings {
    private final JdbcTemplate db;
    private final OrganizationAccess access;
    private final PartnerDirectory directory;

    enum Status { UNCONFIRMED, SI_SMALL_BUSINESS_EXEMPT, OTHER }

    public record Profile(long revision, Status status, LocalDate validFrom, LocalDate validThrough, String recordedAt, PartnerDirectory.VatStatus fursStatus) {}
    public record Change(Long expectedRevision, Status status, LocalDate validFrom, LocalDate validThrough, Boolean attested) {}

    public InvoiceVatSettings(JdbcTemplate db,OrganizationAccess access,PartnerDirectory directory) {
        this.db=db;this.access=access;this.directory=directory;
    }

    public record DirectoryCheck(Profile profile,PartnerDirectory.VatEvidence evidence,boolean applied) {}

    /** An affirmative public identifier can resolve an unconfirmed or generic status.
     * VAT exemption remains a separate, explicit attestation. */
    @PostMapping("/from-directory")
    @Transactional
    public DirectoryCheck fromDirectory(Principal user,@PathVariable UUID org){
        access.require(user,org,true);
        String issuerTax=db.queryForObject("select tax_number from organizations where id=? for update",String.class,org);
        Profile current=read(org);
        var evidence=directory.vat(issuerTax);
        boolean identified=switch(evidence.status()){
            case IDENTIFIED,LIMITED,GROUP->true;
            default->false;
        };
        if(!identified||current.status()==Status.SI_SMALL_BUSINESS_EXEMPT||current.fursStatus()==evidence.status())
            return new DirectoryCheck(current,evidence,false);
        var next=save(user,org,new Change(current.revision(),Status.OTHER,null,null,false),evidence.status(),
            PartnerDirectory.normalize(issuerTax).orElseThrow());
        return new DirectoryCheck(next,evidence,true);
    }

    @GetMapping
    public Profile get(Principal user,@PathVariable UUID org) {
        access.require(user,org,false);
        return read(org);
    }

    @PutMapping
    @Transactional
    public Profile save(Principal user,@PathVariable UUID org,@RequestBody Change command) {
        return save(user,org,command,null,null);
    }

    private Profile save(Principal user,UUID org,Change command,PartnerDirectory.VatStatus fursStatus,String fursTaxNumber) {
        access.require(user,org,true);
        validate(command);
        db.queryForObject("select id from organizations where id=? for update",UUID.class,org);
        // Recheck the actor on the write path after waiting for the organization lock.
        var actors=db.queryForList("""
            select u.id from users u join memberships m on m.user_id=u.id
            where u.username=? and u.enabled and m.organization_id=? and m.role='OWNER'
            """,UUID.class,user.getName(),org);
        if(actors.isEmpty())throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        var previous=read(org);
        if(previous.revision()!=command.expectedRevision())throw new ResponseStatusException(HttpStatus.CONFLICT,"VAT settings changed");
        db.update("""
            insert into invoice_vat_attestations(organization_id,status,valid_from,valid_through,recorded_by,furs_status,furs_tax_number)
            values(?,?,?,?,?,?,?)
            """,org,command.status().name(),command.validFrom(),command.validThrough(),actors.getFirst(),fursStatus==null?null:fursStatus.name(),fursTaxNumber);
        return read(org);
    }

    static void validate(Change c) {
        if(c.expectedRevision()==null||c.expectedRevision()<0||c.status()==null)throw bad();
        if(c.status()==Status.SI_SMALL_BUSINESS_EXEMPT){
            if(!Boolean.TRUE.equals(c.attested())||c.validFrom()==null||c.validThrough()==null
                ||c.validFrom().getYear()<1900||c.validThrough().getYear()>9999
                ||c.validThrough().isBefore(c.validFrom()))throw bad();
        } else if(c.validFrom()!=null||c.validThrough()!=null||Boolean.TRUE.equals(c.attested()))throw bad();
    }

    private Profile read(UUID org){
        var rows=db.query("""
            select a.id,a.status,a.valid_from,a.valid_through,a.furs_status,a.furs_tax_number,o.tax_number,to_char(a.recorded_at at time zone 'UTC','YYYY-MM-DD"T"HH24:MI:SS"Z"') as recorded_at
            from invoice_vat_attestations a join organizations o on o.id=a.organization_id
            where a.organization_id=? order by a.id desc limit 1
            """,(rs,row)->{
                String furs=rs.getString("furs_status");
                // A historic FURS match does not describe a different issuer tax number.
                if(furs!=null&&!PartnerDirectory.normalize(rs.getString("tax_number")).orElse("").equals(rs.getString("furs_tax_number")))
                    return new Profile(rs.getLong("id"),Status.UNCONFIRMED,null,null,null,null);
                return new Profile(rs.getLong("id"),Status.valueOf(rs.getString("status")),
                    rs.getObject("valid_from",LocalDate.class),rs.getObject("valid_through",LocalDate.class),rs.getString("recorded_at"),
                    furs==null?null:PartnerDirectory.VatStatus.valueOf(furs));
            },org);
        return rows.isEmpty()?new Profile(0,Status.UNCONFIRMED,null,null,null,null):rows.getFirst();
    }

    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid VAT status");}
}
