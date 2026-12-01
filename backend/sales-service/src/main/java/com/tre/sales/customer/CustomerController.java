package com.tre.sales.customer;

import com.tre.sales.customer.CustomerService.Customer;
import com.tre.sales.customer.CustomerService.CustomerRequest;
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
@RequestMapping("/v1/customers")
class CustomerController {

    private static final String VIEW = "hasAnyAuthority('POS_BILL','POS_CUSTOMER_MANAGE','POS_RETURN')";

    private final CustomerService customers;

    CustomerController(CustomerService customers) {
        this.customers = customers;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    List<Customer> find(@RequestParam(required = false) String mobile, @RequestParam(required = false) String gstin) {
        return customers.find(mobile, gstin);
    }

    @GetMapping("/{id}")
    @PreAuthorize(VIEW)
    Customer get(@PathVariable long id) {
        return customers.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('POS_CUSTOMER_MANAGE')")
    Customer create(@Valid @RequestBody CustomerRequest request) {
        return customers.create(request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('POS_CUSTOMER_MANAGE')")
    Customer update(@PathVariable long id, @Valid @RequestBody CustomerRequest request) {
        return customers.update(id, request);
    }
}
