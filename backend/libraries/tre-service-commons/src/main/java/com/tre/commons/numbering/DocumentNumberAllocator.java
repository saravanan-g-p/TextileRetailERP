package com.tre.commons.numbering;

import com.tre.commons.error.BusinessException;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gap-free numbers per doc type x location x FY (BR-DOC-01/02) from {@code document_series}.
 * The row is locked inside the posting transaction, so a rolled-back posting does not burn a number.
 * A missing series is created on first use as {@code <locationCode>/<fy>/} + 6 digits, which fits
 * the 16-character limit (BR-DOC-02) and can be changed by an admin before first use.
 */
public class DocumentNumberAllocator {

    private final JdbcTemplate jdbc;

    public DocumentNumberAllocator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String next(String docType, long locationId, String locationCode, String fyCode, String typeLetter) {
        List<Series> rows = lock(docType, locationId, fyCode);
        if (rows.isEmpty()) {
            String prefix = locationCode + "/" + fyCode + "/" + (typeLetter == null ? "" : typeLetter);
            int width = Math.min(6, 16 - prefix.length());
            jdbc.update("INSERT IGNORE INTO document_series (doc_type, location_id, fy_code, prefix, number_width, created_by,"
                    + " updated_by) VALUES (?,?,?,?,?, 'system', 'system')", docType, locationId, fyCode, prefix, width);
            rows = lock(docType, locationId, fyCode);
        }
        Series s = rows.getFirst();
        if (!s.active()) {
            throw BusinessException.conflict("DOC-409-SERIES-INACTIVE", "Document series " + docType + " is inactive.");
        }
        String number = s.prefix() + String.format("%0" + s.width() + "d", s.next());
        if (number.length() > s.maxLength() || String.valueOf(s.next()).length() > s.width()) {
            throw BusinessException.conflict("DOC-409-SERIES-EXHAUSTED", "Document series " + s.prefix() + " is exhausted.");
        }
        jdbc.update("UPDATE document_series SET next_number = next_number + 1, updated_by='system' WHERE id=?", s.id());
        return number;
    }

    private List<Series> lock(String docType, long locationId, String fyCode) {
        return jdbc.query("SELECT id, prefix, next_number, number_width, max_length, active FROM document_series"
                        + " WHERE doc_type=? AND location_id=? AND fy_code=? FOR UPDATE",
                (rs, i) -> new Series(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5),
                        rs.getBoolean(6)),
                docType, locationId, fyCode);
    }

    private record Series(long id, String prefix, int next, int width, int maxLength, boolean active) {
    }
}
