package com.tre.purchase.vendor;

import com.tre.commons.api.PageResponse;
import com.tre.purchase.vendor.VendorDtos.AddBankAccountRequest;
import com.tre.purchase.vendor.VendorDtos.BankAccount;
import com.tre.purchase.vendor.VendorDtos.RevealedBankAccount;
import com.tre.purchase.vendor.VendorDtos.StatusRequest;
import com.tre.purchase.vendor.VendorDtos.Vendor;
import com.tre.purchase.vendor.VendorDtos.VendorDetail;
import com.tre.purchase.vendor.VendorDtos.VendorItem;
import com.tre.purchase.vendor.VendorDtos.VendorItemRequest;
import com.tre.purchase.vendor.VendorDtos.VendorRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/vendors")
class VendorController {

    private final VendorService vendors;

    VendorController(VendorService vendors) {
        this.vendors = vendors;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('VENDOR_VIEW')")
    PageResponse<Vendor> search(@RequestParam(required = false) String q, @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return vendors.search(q, status, page, size);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('VENDOR_VIEW')")
    VendorDetail detail(@PathVariable long id) {
        return vendors.detail(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('VENDOR_MANAGE')")
    VendorDetail create(@Valid @RequestBody VendorRequest request) {
        return vendors.create(request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('VENDOR_MANAGE')")
    VendorDetail update(@PathVariable long id, @Valid @RequestBody VendorRequest request) {
        return vendors.update(id, request);
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("hasAuthority('VENDOR_MANAGE')")
    Vendor status(@PathVariable long id, @Valid @RequestBody StatusRequest request) {
        return vendors.changeStatus(id, request);
    }

    @GetMapping("/{id}/bank-accounts")
    @PreAuthorize("hasAuthority('VENDOR_VIEW')")
    List<BankAccount> bankAccounts(@PathVariable long id) {
        vendors.vendor(id);
        return vendors.bankAccounts(id);
    }

    @PostMapping("/{id}/bank-accounts")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('VENDOR_MANAGE')")
    BankAccount addBankAccount(@PathVariable long id, @Valid @RequestBody AddBankAccountRequest request) {
        return vendors.addBankAccount(id, request);
    }

    @PostMapping("/{id}/bank-accounts/{accountId}/verify")
    @PreAuthorize("hasAuthority('VENDOR_BANK_VIEW')")
    BankAccount verify(@PathVariable long id, @PathVariable long accountId) {
        return vendors.verifyBankAccount(id, accountId);
    }

    @PostMapping("/{id}/bank-accounts/{accountId}/deactivate")
    @PreAuthorize("hasAuthority('VENDOR_MANAGE')")
    BankAccount deactivate(@PathVariable long id, @PathVariable long accountId) {
        return vendors.deactivateBankAccount(id, accountId);
    }

    @PostMapping("/{id}/bank-accounts/{accountId}/reveal")
    @PreAuthorize("hasAuthority('VENDOR_BANK_VIEW')")
    RevealedBankAccount reveal(@PathVariable long id, @PathVariable long accountId) {
        return vendors.reveal(id, accountId);
    }

    @GetMapping("/{id}/items")
    @PreAuthorize("hasAuthority('VENDOR_VIEW')")
    List<VendorItem> items(@PathVariable long id) {
        return vendors.items(id);
    }

    @PutMapping("/{id}/items")
    @PreAuthorize("hasAuthority('VENDOR_MANAGE')")
    VendorItem upsertItem(@PathVariable long id, @Valid @RequestBody VendorItemRequest request) {
        return vendors.upsertItem(id, request);
    }
}
