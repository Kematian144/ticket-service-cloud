# Ticket Service Cloud Native - Semana 8

Sistema asincrono de gestion de reservas de eventos con tickets usando Spring Boot 3, RabbitMQ en Docker, Azure AD B2C con 2 roles, AWS API Gateway, AWS S3, AWS EFS, Oracle Cloud Database y AWS EC2.

## Arquitectura implementada

1. **Seguridad con Azure AD B2C y Spring Security**:
   - Todos los endpoints estan protegidos mediante JWT OAuth2.
   - Rol `DESCARGA`: acceso exclusivo a los endpoints de descarga de tickets (`GET /api/tickets/{ticketId}/download` y `GET /api/tickets/download`).
   - Rol `ADMIN`: acceso al resto de endpoints de gestion, estadisticas y consumo de colas.

2. **Mensajeria Asincrona con RabbitMQ (2 Colas)**:
   - Cola 1 (`tickets.queue`): recibe los mensajes de tickets generados y modificados.
   - Cola 2 (`tickets.error.queue`): almacena los mensajes que fallaron al enviarse o procesarse mediante Dead Letter Exchange (`tickets.dlx.exchange`).
   - Productor y consumidor desarrollados en Java (`TicketQueueProducer` y `TicketQueueConsumer`).

3. **Persistencia en Oracle Cloud y Almacenamiento AWS**:
   - Tabla `tickets`: almacena los tickets principales.
   - Tabla `tickets_procesados_cola`: nueva tabla en Oracle Cloud donde el endpoint `POST /api/tickets/queue/consume` guarda los mensajes consumidos desde Cola 1.
   - AWS EFS (`/mnt/efs:/app/efs`): almacenamiento temporal del PDF generado.
   - AWS S3 (`duoc-tickets`): almacenamiento persistente de los PDFs bajo `evento/usuario/ticket.pdf`.

## Endpoints registrados en API Gateway

| Metodo | Ruta | Rol requerido | Descripcion |
| --- | --- | --- | --- |
| POST | `/api/tickets/generate` | ADMIN | Genera ticket PDF, guarda en EFS/S3/BD y envia a Cola 1 |
| POST | `/api/tickets/{ticketId}/upload-s3` | ADMIN | Resincroniza ticket desde EFS hacia S3 |
| GET | `/api/tickets/{ticketId}/download` | DESCARGA | Descarga PDF desde S3 por ID |
| GET | `/api/tickets/download` | DESCARGA | Descarga PDF desde S3 por evento y usuario |
| PUT | `/api/tickets/{ticketId}` | ADMIN | Modifica ticket en BD, EFS, S3 y envia a Cola 1 |
| DELETE | `/api/tickets/{ticketId}` | ADMIN | Elimina ticket de S3, EFS y BD |
| GET | `/api/tickets/history` | ADMIN | Consulta historial con filtros |
| GET | `/api/tickets/statistics/{eventId}` | ADMIN | Reporta estadisticas de ventas y reservas |
| POST | `/api/tickets/queue/consume` | ADMIN | Consume Cola 1 y guarda en tabla `tickets_procesados_cola` |
| GET | `/api/tickets/queue/status` | ADMIN | Consulta cantidad de mensajes en Cola 1 y Cola 2 |
| GET | `/api/tickets/queue/records` | ADMIN | Lista registros guardados en `tickets_procesados_cola` |
| POST | `/api/tickets/queue/test-error` | ADMIN | Envia mensaje de prueba fallido hacia Cola 2 |
| GET | `/api/tickets/health` | Autenticado | Diagnostico de servicio, bucket S3, EFS y claims JWT |

## Ejecucion local con Docker Compose

```bash
docker compose up --build -d
```

## Pruebas unitarias

```bash
./mvnw clean test
```
