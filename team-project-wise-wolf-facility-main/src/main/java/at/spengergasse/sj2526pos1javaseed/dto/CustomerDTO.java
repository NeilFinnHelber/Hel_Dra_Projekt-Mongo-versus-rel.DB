package at.spengergasse.sj2526pos1javaseed.dto;

import at.spengergasse.sj2526pos1javaseed.Domain.Address;
import at.spengergasse.sj2526pos1javaseed.Domain.Customer;

/**
 * kunde für die rest api, gleiche spalten wie die mongo ansicht im frontend
 * billingCount / orderCount = anzahl zeilen in billing_information / order_placement (null = nicht gezählt)
 */
public record CustomerDTO(
        Long id,
        String firstName,
        String lastName,
        String email,
        String nickname,
        String permission,
        String street,
        String city,
        String zipCode,
        String country,
        Long billingCount,
        Long orderCount
) {
    public static CustomerDTO from(Customer customer) {
        return from(customer, null, null);
    }

    public static CustomerDTO from(Customer customer, Long billingCount, Long orderCount) {
        Address a = customer.getAddress();
        return new CustomerDTO(
                customer.getId() != null ? customer.getId().getId() : null,
                customer.getFirstName(),
                customer.getLastName(),
                customer.getEmail() != null ? customer.getEmail().getValue() : null,
                customer.getNickname(),
                customer.getPermission() != null ? customer.getPermission().name() : null,
                a != null ? a.getStreet() : null,
                a != null ? a.getCity() : null,
                a != null ? a.getZipCode() : null,
                a != null ? a.getCountry() : null,
                billingCount,
                orderCount
        );
    }
}
