# Sistema de Gestion de Reservas con Tickets - Semana 6
Asignatura: Desarrollo Cloud Native (CDY2204) - Duoc UC

## Arquitectura Implementada
- Backend: Java 21 + Spring Boot 3.3.4 + Spring Security OAuth2 Resource Server (JWT)
- Persistencia de Datos: Spring Data JPA + MySQL (AWS RDS)
- Almacenamiento Temporal: Amazon EFS montado en /app/efs
- Almacenamiento de Objetos: Amazon S3 real (/{eventoId}/{usuarioId}/{ticketId}.pdf)
- API Manager: AWS API Gateway (HTTP API con JWT Authorizer)
- IDaaS: Microsoft Azure AD / Entra ID (emision y validacion de tokens JWT)
- Despliegue: Docker + GitHub Actions + AWS EC2

## Endpoints Protegidos (/api/tickets)
Todos los endpoints requieren cabecera `Authorization: Bearer <JWT_TOKEN>`:
- GET /api/tickets/health
- POST /api/tickets/generate
- POST /api/tickets/{ticketId}/upload-s3
- GET /api/tickets/{ticketId}/download
- GET /api/tickets/download?eventId=...&userId=...
- PUT /api/tickets/{ticketId}
- DELETE /api/tickets/{ticketId}
- GET /api/tickets/history
- GET /api/tickets/statistics/{eventId}
