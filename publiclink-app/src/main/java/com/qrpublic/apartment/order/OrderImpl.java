package com.qrpublic.apartment.order;

import com.qrpublic.apartment.constant.LinkConstant;
import com.qrpublic.apartment.entity.Order;
import com.qrpublic.apartment.entity.Product;
import com.qrpublic.apartment.entity.SaleEnvironment;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.model.convertor.OrderConvertor;
import com.qrpublic.apartment.order.request.GetMoneyRequest;
import com.qrpublic.apartment.order.request.SellerNoteRequest;
import com.qrpublic.apartment.order.request.SetDeliverRequest;
import com.qrpublic.apartment.repository.OrderRepository;
import com.qrpublic.apartment.repository.ProductRepository;
import com.qrpublic.apartment.repository.SaleEnvironmentRepository;
import com.qrpublic.apartment.requestmodel.OrderDTO;
import com.qrpublic.apartment.saleenv.request.AddOrderRequest;
import com.qrpublic.apartment.saleenv.response.AddOrderResponse;
import com.qrpublic.apartment.service.LinkService;
import com.qrpublic.apartment.template.model.Result;
import com.qrpublic.apartment.template.service.ProcessCallback;
import com.qrpublic.apartment.template.service.PublicLinkServiceTemplate;
import com.qrpublic.apartment.util.Utils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;

import java.util.List;
import java.util.Optional;

@Service
public class OrderImpl implements OrderService {
    @Autowired
    OrderRepository orderRepo;

    @Autowired
    SaleEnvironmentRepository saleEnvironmentRepo;

    @Autowired
    ProductRepository productRepo;

    @Autowired
    LinkService linkService;

    @Autowired
    PublicLinkServiceTemplate publicLinkServiceTemplate;

    @Autowired
    com.qrpublic.apartment.core.service.CoreTimezoneService coreTimezoneService;

    @Autowired
    com.qrpublic.apartment.service.CallerRoleService callerRoleService;

    private final TransactionTemplate transactionTemplate;

    public OrderImpl(PlatformTransactionManager transactionManager) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
    }

    @Override
    public OrderDTO addNewOrder(SaleEnvironment environment, OrderDTO requestOrderDTO) {
        OrderDTO result = null;
        if (Utils.isValidStr(requestOrderDTO.getBuyer())) {
            long orderedTime = System.currentTimeMillis();
            Order newOrder = new Order();
            newOrder.setBuyerName(requestOrderDTO.getBuyer());
            newOrder.setAmount(requestOrderDTO.getAmount());
            newOrder.setNote(requestOrderDTO.getNote());
            newOrder.setSaleEnvironment(environment);

            Order order = orderRepo.save(newOrder);
            if (order.getOrderId() != 0) {
                result = OrderConvertor.createOrderDTO(order, orderedTime, environment.getPublicLink());
            }
        }
        return result;
    }

    @Override
    @Transactional
    public boolean setDelivery(SetDeliverRequest setDeliverRequest, String callerUsername) {
        Optional<Order> order = orderRepo.findById(setDeliverRequest.getOrderId());
        if (order.isPresent()) {
            assertOrderOwnership(order.get(), callerUsername);
            order.get().setDelivered(setDeliverRequest.getDelivered());
            return orderRepo.save(order.get()).isDelivered();
        }
        return false;
    }

    @Override
    @Transactional
    public boolean setGetMoney(GetMoneyRequest getMoneyRequest, String callerUsername) {
        Optional<Order> order = orderRepo.findById(getMoneyRequest.getOrderId());
        if (order.isPresent()) {
            assertOrderOwnership(order.get(), callerUsername);
            order.get().setGetMoney(getMoneyRequest.getGetMoney());
            return orderRepo.save(order.get()).isGetMoney();
        }
        return false;
    }

    @Override
    @Transactional
    public boolean setSellerNote(SellerNoteRequest request, String callerUsername) {
        Optional<Order> findOrder = orderRepo.findById(request.getOrderId());
        if (findOrder.isPresent()) {
            assertOrderOwnership(findOrder.get(), callerUsername);
            findOrder.get().setSellerNote(request.getSellerNote());
            return findOrder.get().getSellerNote().equals(request.getSellerNote());
        }
        return false;
    }

    /**
     * The caller must own the environment the order belongs to, or be an admin
     * acting for the owner. Without this check any authenticated seller could
     * flip another seller's paid/delivered/note fields by guessing an orderId.
     */
    private void assertOrderOwnership(Order order, String callerUsername) {
        if (callerUsername == null || callerUsername.isBlank()) {
            throw new ApplicationException("Caller identity missing.", 401);
        }
        String owner = order.getSaleEnvironment() != null
                && order.getSaleEnvironment().getRequest() != null
                        ? order.getSaleEnvironment().getRequest().getSellerName()
                        : null;
        if (!callerRoleService.isOwnerOrAdmin(callerUsername, owner)) {
            throw new ApplicationException("Order does not belong to this seller.", 403);
        }
    }

    @Override
    public Result<AddOrderResponse> addOrder(AddOrderRequest request, String callerUsername) {
        return publicLinkServiceTemplate.execute(new ProcessCallback<AddOrderRequest, AddOrderResponse>() {
            @Override
            public AddOrderRequest getRequest() {
                return request;
            }

            @Override
            public void preProcess(AddOrderRequest req) {
                Assert.notNull(req, "Request cannot be null");
                Assert.hasText(req.getToken(), "Token is required");
                // 3. Validate the link/token
                Assert.isTrue(linkService.validateLink(req.getToken()), "Invalid or expired link");

                Assert.hasText(req.getBuyerName(), "Buyer name is required");
                Assert.isTrue(req.getAmount() > 0, "Order amount must be positive");
            }

            @Override
            public AddOrderResponse process() {
                return transactionTemplate.execute(status -> {
                    AddOrderRequest req = getRequest();
                    String requestUUID = (String) linkService.extractClaimByKey(req.getToken(),
                            LinkConstant.CLAIM_SUBJECT);
                    // 1. Find environment by public link with pessimistic write lock
                    SaleEnvironment env = saleEnvironmentRepo.findByPublicLinkWithWriteLock(requestUUID)
                            .orElseThrow(() -> new ApplicationException("Environment not found", 404));

                    // 2. Check environment is active
                    if (!env.isState()) {
                        throw new ApplicationException("Environment is inactive", 400);
                    }

                    // 3. Check the sale window itself. state is only flipped hourly
                    // by the scheduler and the seller can move willEndedAt (close
                    // early), so the timestamps compared against DB time are the
                    // precise gate here.
                    final java.sql.Timestamp nowTs = new java.sql.Timestamp(coreTimezoneService.getNow().getTime());
                    if (env.getWillStartedAt() != null && env.getWillStartedAt().after(nowTs)) {
                        throw new ApplicationException("This sale has not started yet.", 400);
                    }
                    if (env.getWillEndedAt() != null && !env.getWillEndedAt().after(nowTs)) {
                        throw new ApplicationException("This sale has ended.", 400);
                    }

                    // 4. Check product stock with write lock — the sold quantity
                    // is the sum of the orders already written, not the
                    // product.amount column: that column was editable through
                    // the seller's edit dialog and can disagree with the orders.
                    // Lock order: environment (row) -> products -> orders, so
                    // concurrent orders for the same link serialize at the
                    // environment row even before the first order exists.
                    List<Product> products = productRepo.findProductsByRequestWithWriteLock(env.getRequest());
                    List<Order> existingOrders = orderRepo.findOrdersBySaleEnvironmentForUpdate(env);
                    int orderedAmount = existingOrders.stream().mapToInt(Order::getAmount).sum();
                    Product stockProduct = null;
                    for (Product p : products) {
                        if (p.getTotal_amount() - orderedAmount >= req.getAmount()) {
                            stockProduct = p;
                            break;
                        }
                    }
                    if (stockProduct == null) {
                        throw new ApplicationException("No products available", 400);
                    }

                    // 5. Create the order. When the caller is authenticated and
                    // not the environment owner, bind their username so the
                    // purchase appears in their own history. Owner-entered
                    // walk-ins stay NULL -- a matching buyerName is not proof
                    // of identity, so historical rows are never backfilled.
                    Order order = new Order();
                    order.setBuyerName(req.getBuyerName());
                    String sellerOwner = env.getRequest() != null ? env.getRequest().getSellerName() : null;
                    if (callerUsername != null && !callerUsername.isBlank()
                            && !callerUsername.equals(sellerOwner)) {
                        order.setBuyerUsername(callerUsername);
                    }
                    order.setAmount(req.getAmount());
                    order.setUnit(req.getUnit());
                    order.setNote(req.getNote());
                    order.setSaleEnvironment(env);
                    order.setDelivered(false);
                    order.setGetMoney(false);
                    order = orderRepo.save(order);

                    // 6. Record the sold quantity on the product so it matches
                    // the orders that actually exist.
                    stockProduct.setAmount(orderedAmount + req.getAmount());
                    productRepo.save(stockProduct);

                    // 7. Build response
                    AddOrderResponse response = new AddOrderResponse();
                    response.setAddedAmount(req.getAmount());
                    return response;
                });
            }
        });
    }
}
