ARG CASECIRCUIT_NGINX_IMAGE=nginx:1.28-alpine
FROM ${CASECIRCUIT_NGINX_IMAGE}
COPY deploy/docker/nginx.conf /etc/nginx/nginx.conf
COPY frontend/dist/ /usr/share/nginx/html/
USER nginx
HEALTHCHECK --interval=20s --timeout=6s --start-period=10s --retries=3 CMD ["wget", "-q", "-O", "/dev/null", "http://127.0.0.1:8081/health"]
ENTRYPOINT ["/usr/sbin/nginx", "-g", "daemon off;"]
