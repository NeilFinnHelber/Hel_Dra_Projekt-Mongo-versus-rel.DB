package at.spengergasse.sj2526pos1javaseed.persistence;

import at.spengergasse.sj2526pos1javaseed.Domain.Customer;
import at.spengergasse.sj2526pos1javaseed.Ids.UserId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface CustomerRepository extends JpaRepository<Customer, UserId> {

    /** [customerId, anzahl billings] für die angegebenen kunden (nur für die rest api, eine abfrage pro seite) */
    @Query("select b.customer.id.id, count(b) from BillingInformation b "
            + "where b.customer.id.id in :ids group by b.customer.id.id")
    List<Object[]> countBillingsByCustomer(@Param("ids") Collection<Long> ids);

    /** [customerId, anzahl bestellungen] für die angegebenen kunden */
    @Query("select p.customer.id.id, count(p) from Order_Placement p "
            + "where p.customer.id.id in :ids group by p.customer.id.id")
    List<Object[]> countOrdersByCustomer(@Param("ids") Collection<Long> ids);
}
