terraform {
  required_version = ">= 1.9"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
}

provider "aws" {
  region = "sa-east-1"
}

# O nome de um bucket é único no mundo todo, então quem aplica escolhe. É o mesmo valor de RECIBOS_BUCKET.
variable "bucket_recibos" {
  description = "Nome do bucket dos recibos"
  type        = string
}

resource "aws_s3_bucket" "recibos" {
  bucket = var.bucket_recibos
}

# Recibo tem dado de cobrança: nunca pode ficar público, nem por engano.
resource "aws_s3_bucket_public_access_block" "recibos" {
  bucket = aws_s3_bucket.recibos.id

  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

# A aplicação só grava recibos: não lê, não lista e não apaga.
data "aws_iam_policy_document" "gravar_recibos" {
  statement {
    actions   = ["s3:PutObject"]
    resources = ["${aws_s3_bucket.recibos.arn}/*"]
  }
}

resource "aws_iam_policy" "gravar_recibos" {
  name   = "recarga-gravar-recibos"
  policy = data.aws_iam_policy_document.gravar_recibos.json
}