package si.mybiz.expenses;

import java.security.Principal;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.server.ResponseStatusException;
import si.mybiz.identity.OrganizationAccess;
import si.mybiz.reports.ExpenseWorkbook;
import static org.junit.jupiter.api.Assertions.*;

class ExpenseExportLimitTest {
    @Test void refusesIncompleteWorkbookWhenMoreThanTwoThousandRecordsMatch() {
        var org=UUID.randomUUID();
        var category=UUID.randomUUID();
        var db=new JdbcTemplate() {
            @Override
            public <T> List<T> query(String sql,RowMapper<T> mapper,Object... values) {
                assertTrue(sql.contains("limit ? offset ?"));
                assertEquals(org,values[0]);
                assertEquals(true,values[1]);
                assertEquals(category,values[2]);
                assertEquals("Widget",values[7]);
                assertEquals(2_001,values[10]);
                assertEquals(0,values[11]);
                @SuppressWarnings("unchecked")
                T row=(T)new ExpenseWorkbook.Row("2026-03-01",null,"Synthetic","ONE","Parts","Widget","0.01");
                return Collections.nCopies(2_001,row);
            }
            @Override
            public <T> List<T> queryForList(String sql,Class<T> element,Object... values) {
                assertEquals(org,values[0]);
                assertEquals("owner",values[1]);
                return List.of(element.cast("OWNER"));
            }
        };
        var controller=new ExpensesController(db,new OrganizationAccess(db));
        Principal owner=()->"owner";
        var denied=assertThrows(ResponseStatusException.class,()->controller.export(owner,org,true," Widget ",category,2026,"sl"));
        assertEquals(HttpStatus.UNPROCESSABLE_CONTENT,denied.getStatusCode());
    }
}
