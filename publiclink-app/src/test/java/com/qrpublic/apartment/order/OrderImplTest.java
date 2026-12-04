package com.qrpublic.apartment.order;

import com.qrpublic.apartment.constant.LinkConstant;
import com.qrpublic.apartment.core.service.CoreTimezoneService;
import com.qrpublic.apartment.entity.Order;
import com.qrpublic.apartment.entity.Product;
import com.qrpublic.apartment.entity.Request;
import com.qrpublic.apartment.entity.SaleEnvironment;
import com.qrpublic.apartment.repository.OrderRepository;
import com.qrpublic.apartment.repository.ProductRepository;
import com.qrpublic.apartment.repository.SaleEnvironmentRepository;
import com.qrpublic.apartment.saleenv.request.AddOrderRequest;
import com.qrpublic.apartment.saleenv.response.AddOrderResponse;
import com.qrpublic.apartment.service.LinkService;
import com.qrpublic.apartment.template.model.Result;
import com.qrpublic.apartment.template.service.PublicLinkServiceTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pins the order gate to the orders that actually exist: the product.amount
 * column used to be editable through the seller's edit dialog, so a product
 * could show "total 10" while amount already equaled 10 and every order was
 * refused as "No products available".
 */
class OrderImplTest {

    private OrderRepository orderRepo;
    private SaleEnvironmentRepository saleEnvironmentRepo;
    private ProductRepository productRepo;
    private LinkService linkService;
    private CoreTimezoneService coreTimezoneService;

    private OrderImpl orderService;
    private SaleEnvironment env;
    private Product product;

    @BeforeEach
    void setUp() {
        orderRepo = mock(OrderRepository.class);
        saleEnvironmentRepo = mock(SaleEnvironmentRepository.class);
        productRepo = mock(ProductRepository.class);
        linkService = mock(LinkService.class);
        coreTimezoneService = mock(CoreTimezoneService.class);

        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        orderService = new OrderImpl(transactionManager);

        ReflectionTestUtils.setField(orderService, "orderRepo", orderRepo);
        ReflectionTestUtils.setField(orderService, "saleEnvironmentRepo", saleEnvironmentRepo);
        ReflectionTestUtils.setField(orderService, "productRepo", productRepo);
        ReflectionTestUtils.setField(orderService, "linkService", linkService);
        ReflectionTestUtils.setField(orderService, "coreTimezoneService", coreTimezoneService);
        ReflectionTestUtils.setField(orderService, "publicLinkServiceTemplate",
                new PublicLinkServiceTemplate());

        env = new SaleEnvironment(new Request());
        env.setState(true);
        product = new Product();
        product.setTotal_amount(10);
        product.setAmount(10); // corrupted: sold says 10 while no order exists

        when(linkService.validateLink("token")).thenReturn(true);
        when(linkService.extractClaimByKey("token", LinkConstant.CLAIM_SUBJECT))
                .thenReturn("request-uuid");
        when(saleEnvironmentRepo.findByPublicLinkWithWriteLock("request-uuid"))
                .thenReturn(Optional.of(env));
        when(coreTimezoneService.getNow()).thenReturn(new Date());
        when(productRepo.findProductsByRequestWithWriteLock(env.getRequest()))
                .thenReturn(List.of(product));
    }

    private AddOrderRequest orderRequest(int amount) {
        AddOrderRequest request = new AddOrderRequest();
        request.setToken("token");
        request.setBuyerName("Buyer");
        request.setAmount(amount);
        request.setUnit("pcs");
        return request;
    }

    @Test
    void refusesWhenNoProductHasEnoughRemainingStock() {
        Order sold = new Order();
        sold.setAmount(10);
        when(orderRepo.findOrdersBySaleEnvironmentForUpdate(env)).thenReturn(List.of(sold));

        Result<AddOrderResponse> result = orderService.addOrder(orderRequest(2), "");

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getErrorCode()).isEqualTo(400);
        assertThat(result.getErrorMessage()).contains("No products available");
    }

    @Test
    void acceptsWhenStockRemainsAndReconcilesProductAmountToTheOrders() {
        when(orderRepo.findOrdersBySaleEnvironmentForUpdate(env)).thenReturn(List.of());
        Order saved = new Order();
        saved.setAmount(2);
        saved.setSaleEnvironment(env);
        when(orderRepo.save(any(Order.class))).thenReturn(saved);

        Result<AddOrderResponse> result = orderService.addOrder(orderRequest(2), "");

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getData().getAddedAmount()).isEqualTo(2);
        // The corrupted 10 is replaced by the orders that actually exist.
        assertThat(product.getAmount()).isEqualTo(2);
        verify(productRepo).save(product);
    }
}
