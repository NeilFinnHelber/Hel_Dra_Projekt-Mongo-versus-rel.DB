package at.spengergasse.sj2526pos1javaseed.services;

import at.spengergasse.sj2526pos1javaseed.Commands.CreateCustomerCommand;
import at.spengergasse.sj2526pos1javaseed.Domain.Customer;
import at.spengergasse.sj2526pos1javaseed.Domain.Film;
import at.spengergasse.sj2526pos1javaseed.Ids.CustomerId;
import at.spengergasse.sj2526pos1javaseed.Ids.FilmId;
import at.spengergasse.sj2526pos1javaseed.Ids.UserId;
import at.spengergasse.sj2526pos1javaseed.persistence.CustomerRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class CustomerService {

    private final CustomerRepository customerRepository;

    // neuen kunden anlegen und in der datenbank speichern
    @Transactional
    public Customer create(@NotNull @Valid CreateCustomerCommand command) {

        if (command.firstName().isBlank() || command.lastName().isBlank() || command.email() == null) {
            throw new IllegalArgumentException("Invalid customer data");
        }

        Customer customer = Customer.builder()
                .id(new UserId(System.currentTimeMillis())) // feste Zahl/Long für Tests
                .firstName(command.firstName())
                .lastName(command.lastName())
                .email(command.email())
                .nickname(command.nickname() != null && !command.nickname().isBlank()
                        ? command.nickname()
                        : command.firstName().toLowerCase() + "_" + command.lastName().toLowerCase() + "_" + System.currentTimeMillis())
                .permission(command.permission() != null
                        ? command.permission()
                        : at.spengergasse.sj2526pos1javaseed.Domain.Permission.Customer)
                .address(command.hasAddress()
                        ? new at.spengergasse.sj2526pos1javaseed.Domain.Address(
                                command.street(), command.city(), command.zipCode(), command.country())
                        : null)
                .build();

        return customerRepository.save(customer);
    }

    // kunden direkt speichern
    public void saveCustomer(Customer customer) {
        customerRepository.save(customer);
    }

    // bestehenden kunden aktualisieren
    public void updateCustomer(Customer customer) {
        customerRepository.save(customer);
    }

    // kunden anhand der id löschen
    public void deleteCustomer(UserId id) {
        customerRepository.deleteById(id);
    }

    // einen kunden anhand der id laden, fehler wenn nicht gefunden
    public Customer getById(UserId id) {
        return customerRepository.findById(id)
                .orElseThrow(() -> new java.util.NoSuchElementException("Customer not found: " + id));
    }

    // alle kunden als liste zurückgeben
    public java.util.List<Customer> getAll() {
        return customerRepository.findAll();
    }

    /**
     * anzahl billings und bestellungen pro kunde: customerId -> [billings, bestellungen]
     * zwei gruppierte abfragen für alle ids (statt lazy listen pro kunde zu laden)
     */
    @Transactional(readOnly = true)
    public java.util.Map<Long, long[]> countRelations(java.util.Collection<Long> customerIds) {
        java.util.Map<Long, long[]> counts = new java.util.HashMap<>();
        if (customerIds == null || customerIds.isEmpty()) {
            return counts;
        }
        for (Object[] row : customerRepository.countBillingsByCustomer(customerIds)) {
            counts.computeIfAbsent((Long) row[0], k -> new long[2])[0] = (Long) row[1];
        }
        for (Object[] row : customerRepository.countOrdersByCustomer(customerIds)) {
            counts.computeIfAbsent((Long) row[0], k -> new long[2])[1] = (Long) row[1];
        }
        return counts;
    }

    // alle kunden seitenweise zurückgeben
    public Page<Customer> getAll(Pageable pageable) {
        return customerRepository.findAll(pageable);
    }
}
