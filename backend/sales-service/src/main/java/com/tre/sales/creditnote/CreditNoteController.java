package com.tre.sales.creditnote;

import com.tre.sales.creditnote.CreditNoteService.CreditNoteView;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Credit note lookup at the counter, before it is offered as payment. */
@RestController
@RequestMapping("/v1/credit-notes")
@PreAuthorize("hasAnyAuthority('POS_BILL','POS_RETURN')")
class CreditNoteController {

    private final CreditNoteService creditNotes;

    CreditNoteController(CreditNoteService creditNotes) {
        this.creditNotes = creditNotes;
    }

    @GetMapping("/by-number")
    CreditNoteView byNumber(@RequestParam String number) {
        return creditNotes.byNumber(number);
    }

    @GetMapping("/{id}")
    CreditNoteView get(@PathVariable long id) {
        return creditNotes.view(id);
    }
}
