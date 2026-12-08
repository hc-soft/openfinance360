# Open Finance 360
Open source project is to manage finance (like finary for example) using web interface. 

## Goal
This project was made to learn Kotlin/Spring Boot Backend and React Frontend. We will use a Postgres database and Docker (to allow to deploy locally or in cloud)
Use Google authentication at the beginning and extend to some other OAuth providers

## Features
- Define accounts
  - Manage support like "Assurance Vie", "PEA", "CTO", "Livrets"
  - Store history of operations
  - Store history of values
  - Allow interest value change (history)
- Dashboards
- Automatic update stocks values (ETF, SCPI, ...)
- Automatic synchronization with bank accounts (in a later version)
- In-premise or Cloud based using Docker
- Manage accounts and permissions (using OAuth - Google in first version)

## Technology
### Backend
- Kotlin
- Spring Boot
- Postgres Database to store data
  
### Frontend
- React
  - Google OAuth
  - Use Kotlin API
  
### Data
- PostgreSQL database

### Infrastructure 
- Docker containers
  - Front end
  - Backend
  - Database
- Host
  - on-premise
  - cloud (AWS, Azure, GCP, Scaleway,...)
